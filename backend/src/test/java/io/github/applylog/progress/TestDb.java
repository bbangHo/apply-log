package io.github.applylog.progress;

import java.util.UUID;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * progress 테스트용 PostgreSQL. Spring 컨텍스트 없이 V1 마이그레이션만 올린다(jqwik·PIT에서도 쓰려고).
 * JVM마다 컨테이너 하나를 띄워 같이 쓰고, 테스트마다 새 사용자를 만들어 데이터를 나눈다.
 */
public final class TestDb {

	private static JdbcClient db;

	private TestDb() {
	}

	public static boolean dockerAvailable() {
		return DockerClientFactory.instance().isDockerAvailable();
	}

	public static synchronized JdbcClient jdbc() {
		if (db == null) {
			PostgreSQLContainer pg = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));
			pg.start();
			HikariDataSource ds = new HikariDataSource();
			ds.setJdbcUrl(pg.getJdbcUrl());
			ds.setUsername(pg.getUsername());
			ds.setPassword(pg.getPassword());
			Flyway.configure().dataSource(ds).load().migrate();
			db = JdbcClient.create(ds);
		}
		return db;
	}

	public static long newUser() {
		return jdbc().sql("INSERT INTO users (email) VALUES (?) RETURNING id")
			.param(UUID.randomUUID() + "@test")
			.query(Long.class)
			.single();
	}

	/** 메일 수신은 6단계라 테스트에서 메일 기록 행을 직접 넣는다. */
	static long newMailEvent(long userId) {
		return jdbc().sql("""
				INSERT INTO mail_events (user_id, message_id, from_address, subject, body_text, received_at, status)
				VALUES (?, ?, 'hr@example.com', '제목', '본문', now(), 'PENDING') RETURNING id""")
			.params(userId, UUID.randomUUID().toString())
			.query(Long.class)
			.single();
	}

	static long newMailEvent(long userId, long applicationId) {
		long id = newMailEvent(userId);
		jdbc().sql("UPDATE mail_events SET application_id = ? WHERE id = ?").params(applicationId, id).update();
		return id;
	}

	/** 메일로 새로 만든 지원: 첫 단계 이력이 메일 출처(지원완료). 돌려주는 값: {지원 id, 이력 id, 메일 id} */
	static long[] applicationWithMailFirstChange(long userId) {
		long company = jdbc().sql("INSERT INTO companies (user_id, name) VALUES (?, ?) RETURNING id")
			.params(userId, UUID.randomUUID().toString()).query(Long.class).single();
		long app = jdbc().sql("""
				INSERT INTO applications (user_id, company_id, stage, stage_round, outcome)
				VALUES (?, ?, 'APPLIED', 1, 'IN_PROGRESS') RETURNING id""")
			.params(userId, company).query(Long.class).single();
		long mail = newMailEvent(userId, app);
		long change = jdbc().sql("""
				INSERT INTO stage_changes (application_id, stage, stage_round, outcome, source, mail_event_id)
				VALUES (?, 'APPLIED', 1, 'IN_PROGRESS', 'MAIL', ?) RETURNING id""")
			.params(app, mail).query(Long.class).single();
		return new long[] { app, change, mail };
	}

	static boolean misclassified(long mailEventId) {
		return jdbc().sql("SELECT misclassified FROM mail_events WHERE id = ?").param(mailEventId).query(Boolean.class).single();
	}

}
