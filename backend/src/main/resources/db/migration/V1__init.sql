-- docs/스키마-초안.md의 SQL을 그대로 옮겼다.
CREATE TABLE users (
  id          BIGSERIAL PRIMARY KEY,
  email       TEXT NOT NULL UNIQUE,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE companies (
  id          BIGSERIAL PRIMARY KEY,
  user_id     BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name        TEXT NOT NULL,
  -- 매칭 보조용. 채용 솔루션(그리팅 등)이 대신 보내는 메일이 많아 발신 도메인만으로는 못 찾는다.
  mail_domains TEXT[] NOT NULL DEFAULT '{}',
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (user_id, name)
);

CREATE TABLE postings (
  id          BIGSERIAL PRIMARY KEY,
  user_id     BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  company_id  BIGINT NOT NULL REFERENCES companies(id),
  title       TEXT NOT NULL,
  url         TEXT,
  raw_text    TEXT,              -- 붙여넣은 공고 원문
  deadline_at TIMESTAMPTZ,
  created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE applications (
  id              BIGSERIAL PRIMARY KEY,
  user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  company_id      BIGINT NOT NULL REFERENCES companies(id),
  posting_id      BIGINT UNIQUE REFERENCES postings(id),   -- 지원 1건에 공고 0~1건
  stage           TEXT NOT NULL CHECK (stage IN ('INTERESTED','APPLIED','DOCUMENT_PASSED','CODING_TEST','INTERVIEW')),
  stage_round     SMALLINT NOT NULL DEFAULT 1,             -- 차수
  outcome         TEXT NOT NULL DEFAULT 'IN_PROGRESS' CHECK (outcome IN ('IN_PROGRESS','PASSED','FAILED','WITHDRAWN')),
  applied_at      TIMESTAMPTZ,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE mail_events (
  id              BIGSERIAL PRIMARY KEY,
  user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  message_id      TEXT NOT NULL,                 -- 메일 헤더 Message-ID, 중복 수신 방지
  from_address    TEXT NOT NULL,
  subject         TEXT NOT NULL,
  body_text       TEXT NOT NULL,
  received_at     TIMESTAMPTZ NOT NULL,
  category        TEXT CHECK (category IN ('RECEIVED','DOCUMENT_PASSED','CODING_TEST','INTERVIEW','FINAL_PASSED','REJECTED','IRRELEVANT')),
  confidence      NUMERIC(3,2),                  -- 확신도 0~1
  classified_by   TEXT CHECK (classified_by IN ('RULE','LLM','USER')),
  application_id  BIGINT REFERENCES applications(id) ON DELETE SET NULL,   -- 매칭 결과
  status          TEXT NOT NULL CHECK (status IN ('PENDING','APPLIED','IN_REVIEW','IGNORED','RESOLVED')),
  misclassified   BOOLEAN NOT NULL DEFAULT false,  -- 되돌리기·사용자 수정 시 true, 정확도 측정용
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (user_id, message_id)
);

CREATE TABLE stage_changes (                     -- 단계 이력
  id              BIGSERIAL PRIMARY KEY,
  application_id  BIGINT NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
  stage           TEXT NOT NULL CHECK (stage IN ('INTERESTED','APPLIED','DOCUMENT_PASSED','CODING_TEST','INTERVIEW')),  -- 바뀐 뒤 값. 직전 값은 이전 행
  stage_round     SMALLINT NOT NULL,
  outcome         TEXT NOT NULL CHECK (outcome IN ('IN_PROGRESS','PASSED','FAILED','WITHDRAWN')),
  source          TEXT NOT NULL CHECK (source IN ('MANUAL','MAIL','POSTING_PASTE')),  -- 변경 출처
  mail_event_id   BIGINT REFERENCES mail_events(id),   -- 근거 메일
  reverted_at     TIMESTAMPTZ,                   -- 되돌리기한 시각
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE mail_sync_state (                   -- IMAP 이어 읽기 위치
  user_id         BIGINT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  uid_validity    BIGINT NOT NULL,
  last_uid        BIGINT NOT NULL
);

CREATE TABLE llm_calls (                         -- LLM 호출 기록 (BR-LLM-01)
  id              BIGSERIAL PRIMARY KEY,
  user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  purpose         TEXT NOT NULL CHECK (purpose IN ('MAIL_CLASSIFY','POSTING_PARSE','AGENT')),
  model           TEXT NOT NULL,
  input_tokens    INT,
  output_tokens   INT,
  duration_ms     INT NOT NULL,
  succeeded       BOOLEAN NOT NULL,
  mail_event_id   BIGINT REFERENCES mail_events(id) ON DELETE CASCADE,  -- 메일 분류일 때
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- 2차: 자기소개서
CREATE TABLE cover_letter_questions (            -- 자소서 문항
  id              BIGSERIAL PRIMARY KEY,
  application_id  BIGINT NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
  position        SMALLINT NOT NULL,
  question        TEXT NOT NULL,
  char_limit      INT
);

CREATE TABLE answer_versions (                   -- 답변 버전
  id              BIGSERIAL PRIMARY KEY,
  question_id     BIGINT NOT NULL REFERENCES cover_letter_questions(id) ON DELETE CASCADE,
  version         INT NOT NULL,
  content         TEXT NOT NULL,
  copied_from_id  BIGINT REFERENCES answer_versions(id) ON DELETE SET NULL,   -- 가져온 출처
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  UNIQUE (question_id, version)
);

-- ADR 0002: 1인용이라 사용자 행 1개를 둔다.
INSERT INTO users (email) VALUES ('me@localhost');
