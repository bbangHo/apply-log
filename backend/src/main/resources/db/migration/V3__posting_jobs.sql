-- 공고 분석 작업 (BR-PST-02). 링크나 공고 글을 받으면 바로 만들고, 분석은 뒤에서 한다.
-- 분석이 끝나면 BR-PST-01로 지원을 만들고 application_id를 채운다. 화면이 결과를 본 뒤 지운다.
CREATE TABLE posting_jobs (
  id              BIGSERIAL PRIMARY KEY,
  user_id         BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  url             TEXT,                          -- 공고 링크 (공고 글만 받았으면 null)
  raw_text        TEXT,                          -- 사용자가 붙여넣은 공고 글 (있으면 링크를 읽지 않는다)
  status          TEXT NOT NULL CHECK (status IN ('ANALYZING','DONE','NEEDS_TEXT','NEEDS_INPUT')),
  detail          TEXT,                          -- 실패 이유 (화면에 보여 준다)
  application_id  BIGINT REFERENCES applications(id) ON DELETE SET NULL,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
  CHECK (url IS NOT NULL OR raw_text IS NOT NULL)
);
