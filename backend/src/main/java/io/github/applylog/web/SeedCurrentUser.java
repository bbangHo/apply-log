package io.github.applylog.web;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** ADR 0002: 로그인 전까지는 V1이 넣은 시드 사용자 한 명이 현재 사용자다. 서비스화하면 이 클래스만 바꾼다. */
@Component
class SeedCurrentUser implements CurrentUser {

	static final String SEED_EMAIL = "me@localhost";

	private final JdbcClient db;

	private volatile Long id;

	SeedCurrentUser(JdbcClient db) {
		this.db = db;
	}

	@Override
	public long id() {
		if (id == null) {
			id = db.sql("SELECT id FROM users WHERE email = ?").param(SEED_EMAIL).query(Long.class).single();
		}
		return id;
	}

}
