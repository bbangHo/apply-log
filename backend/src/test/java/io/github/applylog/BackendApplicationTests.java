package io.github.applylog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import io.github.applylog.web.CurrentUser;
import org.testcontainers.junit.jupiter.Testcontainers;

// Docker가 없으면 건너뛴다(빌드가 멈추거나 실패하지 않게). CI에는 Docker가 있어 항상 돈다.
@Testcontainers(disabledWithoutDocker = true)
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class BackendApplicationTests {

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void flywayAppliesV1AndSeedsOneUser() {
		// ADR 0002: 사용자 행 1개
		assertThat(jdbc.queryForObject("SELECT count(*) FROM users", Integer.class)).isEqualTo(1);
	}

	@Autowired
	CurrentUser currentUser;

	// BR-USR-01 (docs/규칙.md:16): 지금 현재 사용자는 시드 사용자다 (ADR 0002)
	@Test
	void BR_USR_01_현재_사용자는_시드_사용자() {
		assertThat(currentUser.id()).isEqualTo(jdbc.queryForObject("SELECT id FROM users WHERE email = 'me@localhost'", Long.class));
	}

}
