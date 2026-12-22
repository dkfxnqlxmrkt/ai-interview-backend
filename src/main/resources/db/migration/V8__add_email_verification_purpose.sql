-- AIS-85: 인증 코드 용도 구분 (가입, 아이디 찾기, 비밀번호 재설정). 이메일·용도당 1행으로 바꾸고 용도가 다른 코드는 서로 쓰지 못하게 한다.
ALTER TABLE email_verifications ADD COLUMN purpose VARCHAR(20) NOT NULL DEFAULT 'SIGNUP';
ALTER TABLE email_verifications ALTER COLUMN purpose DROP DEFAULT;
ALTER TABLE email_verifications
    ADD CONSTRAINT chk_email_verifications_purpose CHECK (purpose IN ('SIGNUP', 'FIND_LOGIN_ID', 'RESET_PASSWORD'));
ALTER TABLE email_verifications DROP CONSTRAINT email_verifications_email_key;
ALTER TABLE email_verifications ADD CONSTRAINT uq_email_verifications_email_purpose UNIQUE (email, purpose);
