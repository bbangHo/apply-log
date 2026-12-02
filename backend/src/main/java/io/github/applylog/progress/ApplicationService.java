package io.github.applylog.progress;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.NoSuchElementException;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지원 등록·수정·삭제, 직접 변경, 메일 반영, 단계 이력, 되돌리기.
 * 모든 메서드는 userId의 데이터만 다룬다 (BR-USR-01). 현재 사용자는 부르는 쪽이 한 곳에서 정해 넘긴다.
 * 오류: 대상 없음(다른 사용자 것 포함) NoSuchElementException, 입력 오류 IllegalArgumentException,
 * 규칙상 할 수 없음 IllegalStateException.
 */
@Service
@Transactional
public class ApplicationService {

	private static final String SELECT_APPLICATION = """
			SELECT a.id, c.name AS company_name, p.title, p.url,
			       (p.deadline_at AT TIME ZONE 'Asia/Seoul')::date AS deadline,
			       a.stage, a.stage_round, a.outcome, a.updated_at
			FROM applications a
			JOIN companies c ON c.id = a.company_id
			LEFT JOIN postings p ON p.id = a.posting_id
			WHERE a.user_id = :user""";

	private static final String SELECT_CHANGE = """
			SELECT s.id, s.stage, s.stage_round, s.outcome, s.source, s.mail_event_id, s.reverted_at, s.created_at,
			       s.application_id, m.subject AS mail_subject
			FROM stage_changes s
			LEFT JOIN mail_events m ON m.id = s.mail_event_id""";

	private static final RowMapper<Application> APPLICATION = (rs, i) -> new Application(rs.getLong("id"),
			rs.getString("company_name"), rs.getString("title"), rs.getString("url"),
			rs.getObject("deadline", LocalDate.class), Stage.valueOf(rs.getString("stage")), rs.getInt("stage_round"),
			Outcome.valueOf(rs.getString("outcome")), rs.getObject("updated_at", OffsetDateTime.class));

	private static final RowMapper<StageChange> CHANGE = (rs, i) -> new StageChange(rs.getLong("id"),
			Stage.valueOf(rs.getString("stage")), rs.getInt("stage_round"), Outcome.valueOf(rs.getString("outcome")),
			ChangeSource.valueOf(rs.getString("source")), rs.getObject("mail_event_id", Long.class),
			rs.getString("mail_subject"), rs.getObject("reverted_at", OffsetDateTime.class),
			rs.getObject("created_at", OffsetDateTime.class));

	private final JdbcClient db;

	public ApplicationService(JdbcClient db) {
		this.db = db;
	}

	@Transactional(readOnly = true)
	public List<Application> list(long userId) {
		return db.sql(SELECT_APPLICATION + " ORDER BY a.updated_at DESC, a.id DESC")
			.param("user", userId)
			.query(APPLICATION)
			.list();
	}

	public Application register(long userId, NewApplication input) {
		Stage stage = input.stage() == null ? Stage.INTERESTED : input.stage(); // BR-APP-01
		return insert(userId, validate(input.info()), stage, ChangeSource.MANUAL, null);
	}

	/** BR-PST-01: 붙여넣은 공고로 회사·공고·지원을 만든다. 처음 단계는 관심, 이력 출처는 공고 붙여넣기. */
	public Application registerPasted(long userId, ApplicationInfo info, String rawText) {
		ApplicationInfo valid = validate(info);
		if (valid.postingTitle() == null) {
			throw new IllegalArgumentException("공고 제목이 비었다");
		}
		if (rawText == null || rawText.isBlank()) {
			throw new IllegalArgumentException("공고 원문이 비었다");
		}
		return insert(userId, valid, Stage.INTERESTED, ChangeSource.POSTING_PASTE, rawText);
	}

	private Application insert(long userId, ApplicationInfo info, Stage stage, ChangeSource source, String rawText) {
		long companyId = companyId(userId, info.companyName());
		Long postingId = info.postingTitle() == null ? null : insertPosting(userId, companyId, info, rawText);
		Progress start = new Progress(stage, 1, Outcome.IN_PROGRESS);
		long id = db.sql("""
				INSERT INTO applications (user_id, company_id, posting_id, stage, stage_round, outcome)
				VALUES (?, ?, ?, ?, ?, ?) RETURNING id""")
			.params(userId, companyId, postingId, stage.name(), start.round(), start.outcome().name())
			.query(Long.class)
			.single();
		insertChange(id, start, source, null); // I4: 처음 값도 이력에 둔다
		return find(userId, id);
	}

	public Application updateInfo(long userId, long applicationId, ApplicationInfo info) {
		find(userId, applicationId);
		Long postingId = postingId(applicationId);
		ApplicationInfo valid = validate(info);
		long companyId = companyId(userId, valid.companyName());
		Long newPostingId = postingId;
		if (valid.postingTitle() == null) {
			newPostingId = null;
		}
		else if (postingId == null) {
			newPostingId = insertPosting(userId, companyId, valid, null);
		}
		else {
			db.sql("""
					UPDATE postings SET company_id = ?, title = ?, url = ?,
					       deadline_at = (CAST(? AS date))::timestamp AT TIME ZONE 'Asia/Seoul'
					WHERE id = ?""")
				.params(companyId, valid.postingTitle(), valid.postingUrl(), valid.deadline(), postingId)
				.update();
		}
		db.sql("UPDATE applications SET company_id = ?, posting_id = ?, updated_at = now() WHERE id = ?")
			.params(companyId, newPostingId, applicationId)
			.update();
		if (postingId != null && newPostingId == null) {
			db.sql("DELETE FROM postings WHERE id = ?").param(postingId).update();
		}
		return find(userId, applicationId);
	}

	/** BR-APP-03: 단계 이력·자소서는 연쇄 삭제, 메일 기록은 연결만 끊김(ON DELETE SET NULL), 공고는 여기서 지운다. */
	public void delete(long userId, long applicationId) {
		find(userId, applicationId);
		Long postingId = postingId(applicationId);
		db.sql("DELETE FROM applications WHERE id = ?").param(applicationId).update();
		if (postingId != null) {
			db.sql("DELETE FROM postings WHERE id = ?").param(postingId).update();
		}
	}

	public Application changeProgress(long userId, long applicationId, ProgressChange requested) {
		Application current = find(userId, applicationId);
		Outcome outcome = requested.outcome();
		if (outcome == null) {
			// BR-PRG-11: 종료된 지원을 다른 단계로 옮기면 진행중.
			// shortcut: 그 밖에 결과를 안 보내면 지금 결과를 그대로 둔다. 규칙에 없음(질문 목록), 정해지면 고친다.
			boolean reopen = current.outcome().closed() && requested.stage() != current.stage();
			outcome = reopen ? Outcome.IN_PROGRESS : current.outcome();
		}
		Progress next = new Progress(requested.stage(), requested.round(), outcome);
		if (next.equals(current.progress())) {
			return current; // 바뀐 게 없으면 이력도 없다 (BR-PRG-08)
		}
		setProgress(applicationId, next);
		insertChange(applicationId, next, ChangeSource.MANUAL, null);
		return find(userId, applicationId);
	}

	/** 메일 판정(MailDecision.decide)을 지원에 적용한다. 메일 처리 상태는 부르는 쪽(mail)이 정한다. */
	public MailDecision applyMail(long userId, long applicationId, long mailEventId, MailCategory category,
			Integer mailRound) {
		Application current = find(userId, applicationId);
		checkMailOwner(userId, mailEventId);
		MailDecision decision = MailDecision.decide(current.progress(), category, mailRound);
		if (decision instanceof MailDecision.Apply(Progress next)) {
			setProgress(applicationId, next);
			insertChange(applicationId, next, ChangeSource.MAIL, mailEventId);
		}
		return decision;
	}

	/**
	 * 확인함에서 사용자가 고른 지원·분류로 메일을 반영한다. 사용자의 결정이라 BR-PRG-03~07로 거르지 않고 분류가 가리키는 값으로 바꾼다.
	 * 바뀐 게 없으면 이력도 없다 (BR-PRG-08). 메일 처리 상태는 부르는 쪽(mail)이 정한다.
	 */
	public Application resolveMail(long userId, long applicationId, long mailEventId, MailCategory category,
			Integer mailRound) {
		if (category == MailCategory.IRRELEVANT) {
			throw new IllegalArgumentException("무관 메일은 반영하지 않고 넘긴다");
		}
		Application current = find(userId, applicationId);
		checkMailOwner(userId, mailEventId);
		Progress next = MailDecision.next(current.progress(), category, mailRound);
		if (!next.equals(current.progress())) {
			setProgress(applicationId, next);
			insertChange(applicationId, next, ChangeSource.MAIL, mailEventId);
		}
		return find(userId, applicationId);
	}

	/**
	 * BR-MAIL-05: 매칭되는 지원이 없는 지원접수 메일로 지원을 만든다. 단계는 지원완료, 회사가 없으면 회사도 만든다.
	 * 첫 이력의 출처는 메일이라 되돌리면 지원 삭제를 안내하게 된다 (BR-PRG-09).
	 */
	public Application registerFromMail(long userId, String companyName, long mailEventId) {
		ApplicationInfo info = validate(new ApplicationInfo(companyName, null, null, null));
		checkMailOwner(userId, mailEventId);
		Progress start = new Progress(Stage.APPLIED, 1, Outcome.IN_PROGRESS);
		long id = db.sql("""
				INSERT INTO applications (user_id, company_id, stage, stage_round, outcome)
				VALUES (?, ?, ?, ?, ?) RETURNING id""")
			.params(userId, companyId(userId, info.companyName()), start.stage().name(), start.round(),
					start.outcome().name())
			.query(Long.class)
			.single();
		insertChange(id, start, ChangeSource.MAIL, mailEventId);
		return find(userId, id);
	}

	@Transactional(readOnly = true)
	public List<StageChange> stageChanges(long userId, long applicationId) {
		find(userId, applicationId);
		return changes(applicationId, false);
	}

	/** @param choice 되돌리지 않은 이력 중 가장 최근이면 무시한다. 아니면 필수 (BR-PRG-09) */
	public RevertResult revert(long userId, long stageChangeId, RevertChoice choice) {
		long applicationId = db.sql("""
				SELECT s.application_id FROM stage_changes s JOIN applications a ON a.id = s.application_id
				WHERE s.id = ? AND a.user_id = ?""")
			.params(stageChangeId, userId)
			.query(Long.class)
			.optional()
			.orElseThrow(() -> new NoSuchElementException("단계 이력 없음: " + stageChangeId));
		StageChange change = changes(applicationId, false).stream()
			.filter(c -> c.id() == stageChangeId)
			.findFirst()
			.orElseThrow();
		if (change.source() != ChangeSource.MAIL) {
			throw new IllegalStateException("메일 출처 이력만 되돌릴 수 있다");
		}
		if (change.revertedAt() != null) {
			throw new IllegalStateException("이미 되돌린 이력이다");
		}
		List<StageChange> live = changes(applicationId, true);
		boolean latest = live.get(live.size() - 1).id() == change.id();
		if (!latest && choice == null) {
			throw new IllegalArgumentException("가장 최근 이력이 아니면 되돌리기 선택지를 골라야 한다");
		}
		if (latest || choice == RevertChoice.ROLLBACK_TO_HERE) {
			Progress before = live.stream()
				.filter(c -> c.id() < change.id())
				.reduce((a, b) -> b)
				.map(StageChange::progress)
				.orElse(null);
			if (before == null) {
				// 직전 이력이 없으면 되돌리지 않고 메일만 표시, 지원 삭제를 안내한다 (BR-PRG-09)
				markMisclassified(change.mailEventId());
				return new RevertResult(find(userId, applicationId), true);
			}
			db.sql("UPDATE stage_changes SET reverted_at = now() WHERE application_id = ? AND id >= ? AND reverted_at IS NULL")
				.params(applicationId, change.id())
				.update();
			setProgress(applicationId, before);
		}
		markMisclassified(change.mailEventId()); // 함께 되돌린 뒤쪽 이력의 메일은 표시하지 않는다 (BR-PRG-09)
		return new RevertResult(find(userId, applicationId), false);
	}

	private void checkMailOwner(long userId, long mailEventId) {
		boolean mine = db.sql("SELECT count(*) FROM mail_events WHERE id = ? AND user_id = ?")
			.params(mailEventId, userId)
			.query(Integer.class)
			.single() > 0;
		if (!mine) {
			throw new NoSuchElementException("메일 없음: " + mailEventId);
		}
	}

	private void markMisclassified(long mailEventId) {
		db.sql("UPDATE mail_events SET misclassified = true WHERE id = ?").param(mailEventId).update();
	}

	private Long postingId(long applicationId) {
		return db.sql("SELECT posting_id FROM applications WHERE id = ?")
			.param(applicationId)
			.query((rs, i) -> rs.getObject("posting_id", Long.class))
			.list()
			.get(0); // single()은 null 값을 받지 않는다
	}

	private List<StageChange> changes(long applicationId, boolean liveOnly) {
		return db.sql(SELECT_CHANGE + " WHERE s.application_id = ?" + (liveOnly ? " AND s.reverted_at IS NULL" : "")
				+ " ORDER BY s.id")
			.param(applicationId)
			.query(CHANGE)
			.list();
	}

	private Application find(long userId, long applicationId) {
		return db.sql(SELECT_APPLICATION + " AND a.id = :id")
			.param("user", userId)
			.param("id", applicationId)
			.query(APPLICATION)
			.optional()
			.orElseThrow(() -> notFound(applicationId));
	}

	private static NoSuchElementException notFound(long applicationId) {
		return new NoSuchElementException("지원 없음: " + applicationId);
	}

	/** 회사 이름은 필수. 공고 제목이 없으면 공고 URL·마감일도 받지 않는다 (postings.title이 NOT NULL). */
	private static ApplicationInfo validate(ApplicationInfo info) {
		if (info.companyName() == null || info.companyName().isBlank()) {
			throw new IllegalArgumentException("회사 이름이 비었다");
		}
		String title = info.postingTitle() == null || info.postingTitle().isBlank() ? null : info.postingTitle().strip();
		if (title == null && (info.postingUrl() != null || info.deadline() != null)) {
			throw new IllegalArgumentException("공고 제목 없이 공고 URL·마감일을 넣을 수 없다");
		}
		return new ApplicationInfo(info.companyName().strip(), title, info.postingUrl(), info.deadline());
	}

	private long companyId(long userId, String name) {
		return db.sql("""
				INSERT INTO companies (user_id, name) VALUES (?, ?)
				ON CONFLICT (user_id, name) DO UPDATE SET name = EXCLUDED.name RETURNING id""")
			.params(userId, name)
			.query(Long.class)
			.single();
	}

	private long insertPosting(long userId, long companyId, ApplicationInfo info, String rawText) {
		// shortcut: 마감일은 한국 시간 그날 0시로 저장한다. 시각까지 받게 되면 API를 date-time으로 바꾼다.
		return db.sql("""
				INSERT INTO postings (user_id, company_id, title, url, deadline_at, raw_text)
				VALUES (?, ?, ?, ?, (CAST(? AS date))::timestamp AT TIME ZONE 'Asia/Seoul', ?) RETURNING id""")
			.params(userId, companyId, info.postingTitle(), info.postingUrl(), info.deadline(), rawText)
			.query(Long.class)
			.single();
	}

	private void setProgress(long applicationId, Progress p) {
		db.sql("UPDATE applications SET stage = ?, stage_round = ?, outcome = ?, updated_at = now() WHERE id = ?")
			.params(p.stage().name(), p.round(), p.outcome().name(), applicationId)
			.update();
	}

	private void insertChange(long applicationId, Progress p, ChangeSource source, Long mailEventId) {
		db.sql("""
				INSERT INTO stage_changes (application_id, stage, stage_round, outcome, source, mail_event_id)
				VALUES (?, ?, ?, ?, ?, ?)""")
			.params(applicationId, p.stage().name(), p.round(), p.outcome().name(), source.name(), mailEventId)
			.update();
	}

}
