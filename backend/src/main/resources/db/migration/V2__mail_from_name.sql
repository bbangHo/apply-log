-- 발신자 표시 이름. 확인함 후보 지원을 다시 계산할 때 매칭(BR-MAIL-07)에 쓴다.
ALTER TABLE mail_events ADD COLUMN from_name TEXT NOT NULL DEFAULT '';
