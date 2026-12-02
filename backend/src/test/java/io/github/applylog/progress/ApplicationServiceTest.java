package io.github.applylog.progress;

import static io.github.applylog.progress.Outcome.*;
import static io.github.applylog.progress.Stage.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

// 근거: docs/규칙.md (줄 번호는 각 테스트 묶음에)
class ApplicationServiceTest {

	ApplicationService service;

	long user;

	@BeforeAll
	static void docker() {
		assumeTrue(TestDb.dockerAvailable(), "Docker가 없어 DB 테스트를 건너뛴다");
	}

	@BeforeEach
	void setUp() {
		service = new ApplicationService(TestDb.jdbc());
		user = TestDb.newUser();
	}

	Application register(String company) {
		return service.register(user, new NewApplication(company, null, null, null, null));
	}

	Application registerAt(Stage stage) {
		return service.register(user, new NewApplication("회사", null, null, null, stage));
	}

	Application change(Application app, Stage stage, int round, Outcome outcome) {
		return service.changeProgress(user, app.id(), new ProgressChange(stage, round, outcome));
	}

	List<StageChange> history(Application app) {
		return service.stageChanges(user, app.id());
	}

	StageChange last(Application app) {
		List<StageChange> h = history(app);
		return h.get(h.size() - 1);
	}

	Application current(Application app) {
		return service.list(user).stream().filter(a -> a.id() == app.id()).findFirst().orElseThrow();
	}

	/** 메일 반영으로 이력을 하나 만든다. 반영되는 메일만 넘긴다. */
	long mail(Application app, MailCategory category, Integer round) {
		long mailId = TestDb.newMailEvent(user);
		assertThat(service.applyMail(user, app.id(), mailId, category, round)).isInstanceOf(MailDecision.Apply.class);
		return mailId;
	}

	@Nested
	class BR_APP_01_등록 { // BR-APP-01 docs/규칙.md:10

		@Test
		void 회사_이름만으로_등록하면_관심() {
			Application app = register("카카오");

			assertThat(app.companyName()).isEqualTo("카카오");
			assertThat(app.stage()).isEqualTo(INTERESTED);
			assertThat(app.postingTitle()).isNull();
			assertThat(app.postingUrl()).isNull();
			assertThat(app.deadline()).isNull();
			// 차수 기본 1, 결과 기본 진행중: docs/스키마-초안.md:40-41
			assertThat(app.round()).isEqualTo(1);
			assertThat(app.outcome()).isEqualTo(IN_PROGRESS);
		}

		@Test
		void 단계를_고르면_그_단계() {
			assertThat(registerAt(APPLIED).stage()).isEqualTo(APPLIED);
			assertThat(registerAt(INTERVIEW).stage()).isEqualTo(INTERVIEW);
		}

		@Test
		void 공고_제목_URL_마감일을_함께() {
			Application app = service.register(user, new NewApplication("네이버", "백엔드 신입", "https://example.com/1",
					LocalDate.of(2026, 12, 10), APPLIED));

			assertThat(app.postingTitle()).isEqualTo("백엔드 신입");
			assertThat(app.postingUrl()).isEqualTo("https://example.com/1");
			assertThat(app.deadline()).isEqualTo(LocalDate.of(2026, 12, 10));
			assertThat(service.list(user)).containsExactly(app);
		}

		@Test // BR-APP-05 docs/규칙.md:14
		void 마감일은_한국_시간_그날_0시로_저장() {
			Application app = service.register(user,
					new NewApplication("네이버", "백엔드", null, LocalDate.of(2026, 12, 10), null));

			// API는 날짜만 돌려주므로 저장된 시각을 직접 본다
			java.time.OffsetDateTime saved = TestDb.jdbc()
				.sql("SELECT p.deadline_at FROM postings p JOIN applications a ON a.posting_id = p.id WHERE a.id = ?")
				.param(app.id()).query((rs, i) -> rs.getObject(1, java.time.OffsetDateTime.class)).single();
			assertThat(saved.toInstant()).isEqualTo(java.time.Instant.parse("2026-12-09T15:00:00Z"));
			assertThat(app.deadline()).isEqualTo(LocalDate.of(2026, 12, 10));
		}

		@Test // BR-APP-06 docs/규칙.md:15
		void 공고_제목_없이_URL이나_마감일만_오면_거절() {
			assertThatThrownBy(() -> service.register(user, new NewApplication("네이버", null, "https://example.com", null, null)))
				.isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> service.register(user, new NewApplication("네이버", " ", null, LocalDate.of(2026, 12, 1), null)))
				.isInstanceOf(IllegalArgumentException.class);
			assertThat(service.list(user)).isEmpty();
		}

		@Test
		void 회사_이름이_비면_거부() {
			assertThatThrownBy(() -> register(" ")).isInstanceOf(IllegalArgumentException.class);
			assertThatThrownBy(() -> register(null)).isInstanceOf(IllegalArgumentException.class);
			assertThat(service.list(user)).isEmpty();
		}

	}

	@Test
	void BR_APP_02_같은_회사에_진행_중인_지원_여러_건() { // BR-APP-02 docs/규칙.md:11
		Application first = register("토스");
		Application second = register("토스");

		assertThat(first.id()).isNotEqualTo(second.id());
		assertThat(service.list(user)).extracting(Application::companyName, Application::outcome)
			.containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("토스", IN_PROGRESS),
					org.assertj.core.groups.Tuple.tuple("토스", IN_PROGRESS));
	}

	@Nested
	class 수정 {

		// 지원 등록·수정은 docs/MVP-범위.md:16. 회사·공고 필드는 BR-APP-01(docs/규칙.md:10)과 같다.
		@Test
		void 회사와_공고_정보를_바꾼다() {
			Application app = register("카카오");

			Application updated = service.updateInfo(user, app.id(),
					new ApplicationInfo("카카오뱅크", "서버 개발", "https://example.com/2", LocalDate.of(2027, 1, 5)));

			assertThat(updated.companyName()).isEqualTo("카카오뱅크");
			assertThat(updated.postingTitle()).isEqualTo("서버 개발");
			assertThat(updated.postingUrl()).isEqualTo("https://example.com/2");
			assertThat(updated.deadline()).isEqualTo(LocalDate.of(2027, 1, 5));
			assertThat(current(app)).isEqualTo(updated);
		}

		@Test
		void 회사_이름을_바꿔도_같은_회사의_다른_지원은_그대로() {
			Application a = register("카카오");
			Application b = register("카카오");

			service.updateInfo(user, a.id(), new ApplicationInfo("라인", null, null, null));

			assertThat(current(a).companyName()).isEqualTo("라인");
			assertThat(current(b).companyName()).isEqualTo("카카오");
		}

		// BR-APP-07 docs/규칙.md:16
		@Test
		void 공고_제목을_비우면_공고를_뗀다() {
			Application app = service.register(user,
					new NewApplication("카카오", "백엔드", "https://example.com", LocalDate.of(2026, 12, 1), null));

			Application updated = service.updateInfo(user, app.id(), new ApplicationInfo("카카오", null, null, null));

			assertThat(updated.postingTitle()).isNull();
			assertThat(updated.postingUrl()).isNull();
			assertThat(updated.deadline()).isNull();
			assertThat(TestDb.jdbc().sql("SELECT count(*) FROM postings WHERE user_id = ?").param(user)
				.query(Integer.class).single()).isZero();
		}

		@Test // BR-APP-06 docs/규칙.md:15
		void 수정도_공고_제목_없이_URL이나_마감일만_오면_거절() {
			Application app = service.register(user, new NewApplication("카카오", "백엔드", null, null, null));

			assertThatThrownBy(() -> service.updateInfo(user, app.id(), new ApplicationInfo("카카오", null, "https://example.com", null)))
				.isInstanceOf(IllegalArgumentException.class);
			assertThat(current(app).postingTitle()).isEqualTo("백엔드");
		}

		@Test
		void 회사_이름이_비면_거부() {
			Application app = register("카카오");
			assertThatThrownBy(() -> service.updateInfo(user, app.id(), new ApplicationInfo("", null, null, null)))
				.isInstanceOf(IllegalArgumentException.class);
		}

	}

	@Test
	void BR_APP_03_삭제하면_공고도_지우고_메일_기록은_연결만_끊는다() { // BR-APP-03 docs/규칙.md:12
		Application app = service.register(user, new NewApplication("카카오", "백엔드", null, null, APPLIED));
		long linked = TestDb.newMailEvent(user, app.id());
		mail(app, MailCategory.DOCUMENT_PASSED, null);

		service.delete(user, app.id());

		assertThat(service.list(user)).isEmpty();
		assertThat(TestDb.jdbc().sql("SELECT count(*) FROM postings WHERE user_id = ?").param(user)
			.query(Integer.class).single()).isZero();
		assertThat(TestDb.jdbc().sql("SELECT count(*) FROM mail_events WHERE id = ? AND application_id IS NULL")
			.param(linked).query(Integer.class).single()).isEqualTo(1);
	}

	@Test
	void BR_APP_03_삭제하면_단계_이력도_함께_지운다() { // BR-APP-03 docs/규칙.md:12
		Application app = register("카카오");
		change(app, APPLIED, 1, IN_PROGRESS);
		Application other = register("네이버");

		service.delete(user, app.id());

		assertThat(service.list(user)).containsExactly(current(other));
		assertThatThrownBy(() -> history(app)).isInstanceOf(NoSuchElementException.class);
		// 단계 이력은 API로 볼 수 없게 되므로 행이 남았는지 직접 센다
		assertThat(TestDb.jdbc().sql("SELECT count(*) FROM stage_changes WHERE application_id = ?").param(app.id())
			.query(Integer.class).single()).isZero();
		assertThat(history(other)).hasSize(1);
	}

	@Nested
	class BR_PRG_08_단계_이력 { // BR-PRG-08 docs/규칙.md:50, I4 docs/규칙.md:113

		@Test // BR-APP-04 docs/규칙.md:13
		void 등록하면_수동_이력이_하나_생긴다() {
			Application app = registerAt(APPLIED);

			assertThat(history(app)).singleElement().satisfies(c -> {
				assertThat(c.progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
				assertThat(c.source()).isEqualTo(ChangeSource.MANUAL);
				assertThat(c.mailEventId()).isNull();
				assertThat(c.revertedAt()).isNull();
			});
		}

		@Test
		void 직접_변경하면_수동_이력() {
			Application app = register("회사");
			change(app, DOCUMENT_PASSED, 1, IN_PROGRESS);

			assertThat(history(app)).hasSize(2);
			assertThat(last(app).progress()).isEqualTo(new Progress(DOCUMENT_PASSED, 1, IN_PROGRESS));
			assertThat(last(app).source()).isEqualTo(ChangeSource.MANUAL);
		}

		@Test
		void 결과만_바뀌어도_이력() {
			Application app = registerAt(INTERVIEW);
			change(app, INTERVIEW, 1, WITHDRAWN);

			assertThat(history(app)).hasSize(2);
			assertThat(last(app).outcome()).isEqualTo(WITHDRAWN);
		}

		@Test
		void 같은_값으로_직접_변경하면_이력이_늘지_않는다() {
			Application app = registerAt(APPLIED);

			assertThat(change(app, APPLIED, 1, IN_PROGRESS)).isEqualTo(app); // 응답은 지금 지원: docs/api/openapi.yaml:100
			assertThat(history(app)).hasSize(1);
		}

		@Test
		void 메일로_반영되면_메일_출처와_근거_메일() {
			Application app = registerAt(APPLIED);
			long mailId = mail(app, MailCategory.DOCUMENT_PASSED, null);

			assertThat(current(app).progress()).isEqualTo(new Progress(DOCUMENT_PASSED, 1, IN_PROGRESS));
			assertThat(last(app).source()).isEqualTo(ChangeSource.MAIL);
			assertThat(last(app).mailEventId()).isEqualTo(mailId);
		}

		@Test
		void 메일이_무시되면_지원도_이력도_그대로() { // BR-PRG-06 docs/규칙.md:48
			Application app = registerAt(APPLIED);
			long mailId = TestDb.newMailEvent(user);

			assertThat(service.applyMail(user, app.id(), mailId, MailCategory.RECEIVED, null))
				.isEqualTo(new MailDecision.Ignore());
			assertThat(current(app)).isEqualTo(app);
			assertThat(history(app)).hasSize(1);
		}

		@Test
		void 메일이_확인함으로_가면_지원도_이력도_그대로() { // BR-PRG-05 docs/규칙.md:47
			Application app = registerAt(CODING_TEST);
			long mailId = TestDb.newMailEvent(user);

			assertThat(service.applyMail(user, app.id(), mailId, MailCategory.DOCUMENT_PASSED, null))
				.isEqualTo(new MailDecision.Review());
			assertThat(current(app)).isEqualTo(app);
			assertThat(history(app)).hasSize(1);
		}

	}

	@Nested
	class BR_PRG_10_직접_변경 { // BR-PRG-10 docs/규칙.md:59

		@Test
		void 앞_단계로도_바꿀_수_있다() {
			Application app = registerAt(INTERVIEW);
			change(app, INTERVIEW, 2, IN_PROGRESS);

			Application changed = change(app, APPLIED, 1, IN_PROGRESS);

			assertThat(changed.progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
			assertThat(current(app).progress()).isEqualTo(changed.progress());
		}

		@Test
		void 작은_차수로도_바꿀_수_있다() {
			Application app = registerAt(INTERVIEW);
			change(app, INTERVIEW, 3, IN_PROGRESS);

			assertThat(change(app, INTERVIEW, 1, IN_PROGRESS).round()).isEqualTo(1);
		}

		@Test
		void 어떤_결과로든_바꿀_수_있다() {
			Application app = registerAt(CODING_TEST);

			assertThat(change(app, CODING_TEST, 1, PASSED).outcome()).isEqualTo(PASSED);
			assertThat(change(app, CODING_TEST, 1, FAILED).outcome()).isEqualTo(FAILED);
			assertThat(change(app, CODING_TEST, 1, IN_PROGRESS).outcome()).isEqualTo(IN_PROGRESS);
		}

	}

	@Nested
	class BR_PRG_11_종료된_지원을_다른_단계로 { // BR-PRG-11 docs/규칙.md:60

		@Test
		void 요청에_결과가_없으면_진행중이_되고_이력에_남는다() {
			Application app = registerAt(INTERVIEW);
			change(app, INTERVIEW, 1, FAILED);

			Application moved = change(app, CODING_TEST, 1, null);

			assertThat(moved.progress()).isEqualTo(new Progress(CODING_TEST, 1, IN_PROGRESS));
			assertThat(last(app).progress()).isEqualTo(new Progress(CODING_TEST, 1, IN_PROGRESS));
			assertThat(last(app).source()).isEqualTo(ChangeSource.MANUAL);
		}

		@Test
		void 요청에_결과가_있으면_그_값() {
			Application app = registerAt(INTERVIEW);
			change(app, INTERVIEW, 1, FAILED);

			assertThat(change(app, CODING_TEST, 1, WITHDRAWN).outcome()).isEqualTo(WITHDRAWN);
			assertThat(last(app).progress()).isEqualTo(new Progress(CODING_TEST, 1, WITHDRAWN));
			assertThat(change(app, APPLIED, 1, IN_PROGRESS).outcome()).isEqualTo(IN_PROGRESS);
		}

		@Test
		void 같은_단계_안에서_바꾸면_결과는_요청대로() { // "다른 단계로 옮기면"이 아닌 경우: BR-PRG-10 docs/규칙.md:59
			Application app = registerAt(INTERVIEW);
			change(app, INTERVIEW, 1, WITHDRAWN);

			assertThat(change(app, INTERVIEW, 2, WITHDRAWN).outcome()).isEqualTo(WITHDRAWN);
		}

	}

	@Nested
	class BR_PRG_09_되돌리기 { // BR-PRG-09 docs/규칙.md:51-58

		@Test
		void 가장_최근_메일_이력은_묻지_않고_이_시점으로() {
			Application app = registerAt(APPLIED);
			long mailId = mail(app, MailCategory.DOCUMENT_PASSED, null);

			Application reverted = service.revert(user, last(app).id(), null).application();

			assertThat(reverted.progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
			assertThat(current(app).progress()).isEqualTo(reverted.progress());
			assertThat(last(app).revertedAt()).isNotNull();
			assertThat(TestDb.misclassified(mailId)).isTrue();
		}

		@Test
		void 가장_최근이면_이_메일만을_골라도_이_시점으로() { // docs/규칙.md:55
			Application app = registerAt(APPLIED);
			mail(app, MailCategory.REJECTED, null);

			Application reverted = service.revert(user, last(app).id(), RevertChoice.MARK_MAIL_ONLY).application();

			assertThat(reverted.progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
			assertThat(last(app).revertedAt()).isNotNull();
		}

		@Test
		void 중간_이력은_선택지_없이_못_한다() {
			Application app = registerAt(APPLIED);
			long mailId = mail(app, MailCategory.DOCUMENT_PASSED, null);
			long changeId = last(app).id();
			mail(app, MailCategory.CODING_TEST, null);

			assertThatThrownBy(() -> service.revert(user, changeId, null)).isInstanceOf(IllegalArgumentException.class);
			assertThat(current(app).stage()).isEqualTo(CODING_TEST);
			assertThat(TestDb.misclassified(mailId)).isFalse();
		}

		@Test
		void 중간_이력을_이_시점으로_되돌리면_뒤_이력까지_되돌리고_직전_값으로() {
			Application app = registerAt(APPLIED);
			long mailId = mail(app, MailCategory.DOCUMENT_PASSED, null);
			long changeId = last(app).id();
			mail(app, MailCategory.CODING_TEST, null);
			change(app, INTERVIEW, 1, IN_PROGRESS);

			Application reverted = service.revert(user, changeId, RevertChoice.ROLLBACK_TO_HERE).application();

			assertThat(reverted.progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
			List<StageChange> h = history(app);
			assertThat(h.get(0).revertedAt()).isNull();
			assertThat(h.subList(1, 4)).allSatisfy(c -> assertThat(c.revertedAt()).isNotNull());
			assertThat(TestDb.misclassified(mailId)).isTrue();
		}

		@Test
		void 중간_이력에_이_메일만_틀렸다고_표시하면_이력과_지원은_그대로() {
			Application app = registerAt(APPLIED);
			long mailId = mail(app, MailCategory.DOCUMENT_PASSED, null);
			long changeId = last(app).id();
			mail(app, MailCategory.CODING_TEST, null);
			List<StageChange> before = history(app);

			Application result = service.revert(user, changeId, RevertChoice.MARK_MAIL_ONLY).application();

			assertThat(result.progress()).isEqualTo(new Progress(CODING_TEST, 1, IN_PROGRESS));
			assertThat(history(app)).isEqualTo(before);
			assertThat(TestDb.misclassified(mailId)).isTrue();
		}

		@Test
		void 가장_최근은_되돌리지_않은_이력_중에서_센다() { // docs/규칙.md:51 "되돌리지 않은 이력 중 가장 최근"
			Application app = registerAt(APPLIED);
			mail(app, MailCategory.DOCUMENT_PASSED, null);
			long changeId = last(app).id();
			mail(app, MailCategory.CODING_TEST, null);
			service.revert(user, last(app).id(), null).application();

			Application reverted = service.revert(user, changeId, null).application();

			assertThat(reverted.progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
		}

		@Test // docs/규칙.md:56
		void 이_시점으로_함께_되돌린_뒤쪽_메일은_틀린_분류로_표시하지_않는다() {
			Application app = registerAt(APPLIED);
			long target = mail(app, MailCategory.DOCUMENT_PASSED, null);
			long changeId = last(app).id();
			long later = mail(app, MailCategory.CODING_TEST, null);

			service.revert(user, changeId, RevertChoice.ROLLBACK_TO_HERE);

			assertThat(TestDb.misclassified(target)).isTrue();
			assertThat(TestDb.misclassified(later)).isFalse();
		}

		@Test // docs/규칙.md:57
		void 직전_이력이_없으면_되돌리지_않고_메일만_표시하고_삭제를_안내() {
			long[] ids = TestDb.applicationWithMailFirstChange(user); // 메일로 새로 만든 지원 (메일로 지원을 만드는 동작은 6단계라 행을 직접 넣는다)

			RevertResult result = service.revert(user, ids[1], null);

			assertThat(result.deleteSuggested()).isTrue();
			assertThat(result.application().progress()).isEqualTo(new Progress(APPLIED, 1, IN_PROGRESS));
			assertThat(service.stageChanges(user, ids[0])).singleElement()
				.satisfies(c -> assertThat(c.revertedAt()).isNull());
			assertThat(TestDb.misclassified(ids[2])).isTrue();
		}

		@Test
		void 메일_출처_이력은_근거_메일_제목을_함께_준다() {
			long[] ids = TestDb.applicationWithMailFirstChange(user);

			assertThat(service.stageChanges(user, ids[0])).singleElement()
				.satisfies(c -> assertThat(c.mailSubject()).isEqualTo("제목"));
		}

		@Test // docs/규칙.md:57
		void 직전_이력이_없으면_이_시점으로를_골라도_되돌리지_않는다() {
			long[] ids = TestDb.applicationWithMailFirstChange(user);
			Application app = service.list(user).get(0);
			change(app, CODING_TEST, 1, IN_PROGRESS);

			RevertResult result = service.revert(user, ids[1], RevertChoice.ROLLBACK_TO_HERE);

			assertThat(result.deleteSuggested()).isTrue();
			assertThat(result.application().stage()).isEqualTo(CODING_TEST);
			assertThat(service.stageChanges(user, ids[0])).allSatisfy(c -> assertThat(c.revertedAt()).isNull());
			assertThat(TestDb.misclassified(ids[2])).isTrue();
		}

		@Test
		void 되돌린_뒤에는_삭제_안내가_없다() {
			Application app = registerAt(APPLIED);
			mail(app, MailCategory.DOCUMENT_PASSED, null);

			assertThat(service.revert(user, last(app).id(), null).deleteSuggested()).isFalse();
		}

		@Test // docs/규칙.md:58
		void 이미_되돌린_이력은_다시_되돌릴_수_없다() {
			Application app = registerAt(APPLIED);
			mail(app, MailCategory.DOCUMENT_PASSED, null);
			long changeId = last(app).id();
			service.revert(user, changeId, null);
			change(app, INTERVIEW, 1, IN_PROGRESS);

			assertThatThrownBy(() -> service.revert(user, changeId, RevertChoice.ROLLBACK_TO_HERE))
				.isInstanceOf(IllegalStateException.class);
			assertThat(current(app).stage()).isEqualTo(INTERVIEW);
		}

		@Test
		void 수동_이력은_되돌릴_수_없다() {
			Application app = registerAt(APPLIED);
			change(app, DOCUMENT_PASSED, 1, IN_PROGRESS);

			assertThatThrownBy(() -> service.revert(user, last(app).id(), null)).isInstanceOf(IllegalStateException.class);
			assertThat(current(app).stage()).isEqualTo(DOCUMENT_PASSED);
		}

	}

	@Nested
	class BR_USR_01_다른_사용자의_지원 { // BR-USR-01 docs/규칙.md:20

		long stranger;

		Application theirs;

		@BeforeEach
		void setUp() {
			stranger = TestDb.newUser();
			theirs = service.register(stranger, new NewApplication("남의 회사", null, null, null, APPLIED));
		}

		@Test
		void 목록에_없다() {
			register("내 회사");
			assertThat(service.list(user)).extracting(Application::companyName).containsExactly("내 회사");
		}

		@Test
		void 바꾸거나_지우거나_볼_수_없다() {
			long mailId = TestDb.newMailEvent(user);
			assertThatThrownBy(() -> service.changeProgress(user, theirs.id(), new ProgressChange(INTERVIEW, 1, IN_PROGRESS)))
				.isInstanceOf(NoSuchElementException.class);
			assertThatThrownBy(() -> service.updateInfo(user, theirs.id(), new ApplicationInfo("x", null, null, null)))
				.isInstanceOf(NoSuchElementException.class);
			assertThatThrownBy(() -> service.applyMail(user, theirs.id(), mailId, MailCategory.INTERVIEW, null))
				.isInstanceOf(NoSuchElementException.class);
			assertThatThrownBy(() -> service.stageChanges(user, theirs.id())).isInstanceOf(NoSuchElementException.class);
			assertThatThrownBy(() -> service.delete(user, theirs.id())).isInstanceOf(NoSuchElementException.class);

			assertThat(service.list(stranger)).containsExactly(theirs);
			assertThat(service.stageChanges(stranger, theirs.id())).hasSize(1);
		}

		@Test
		void 남의_메일_이력을_되돌릴_수_없다() {
			long theirMail = TestDb.newMailEvent(stranger);
			service.applyMail(stranger, theirs.id(), theirMail, MailCategory.DOCUMENT_PASSED, null);
			List<StageChange> h = service.stageChanges(stranger, theirs.id());

			assertThatThrownBy(() -> service.revert(user, h.get(h.size() - 1).id(), null))
				.isInstanceOf(NoSuchElementException.class);
			assertThat(service.list(stranger).get(0).stage()).isEqualTo(DOCUMENT_PASSED);
		}

		@Test
		void 남의_메일을_근거로_내_지원에_반영할_수_없다() {
			Application mine = registerAt(APPLIED);
			long theirMail = TestDb.newMailEvent(stranger);

			assertThatThrownBy(() -> service.applyMail(user, mine.id(), theirMail, MailCategory.DOCUMENT_PASSED, null))
				.isInstanceOf(NoSuchElementException.class);
			assertThat(current(mine).stage()).isEqualTo(APPLIED);
		}

	}

	@Test
	void 없는_지원은_NoSuchElement() {
		assertThatThrownBy(() -> service.changeProgress(user, -1, new ProgressChange(APPLIED, 1, IN_PROGRESS)))
			.isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.revert(user, -1, null)).isInstanceOf(NoSuchElementException.class);
	}

}
