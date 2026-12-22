-- AIS-84: 가입 이메일 인증 코드, Google 계정 연결 대기(기존 계정 비밀번호 확인)

-- 가입 이메일 인증 (이메일당 1행, 코드는 원문 대신 SHA-256 해시, 가입하면 삭제)
CREATE TABLE email_verifications (
    idx             BIGSERIAL PRIMARY KEY,
    email           VARCHAR(255) NOT NULL UNIQUE,
    code_hash       VARCHAR(64) NOT NULL,
    expires_at      TIMESTAMP NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    sent_at         TIMESTAMP NOT NULL,
    verified_at     TIMESTAMP,
    created_at      TIMESTAMP NOT NULL DEFAULT NOW()
);

-- Google 로그인 후 기존 계정 비밀번호 확인을 기다리는 연결 요청 (토큰 해시, 짧은 만료, 연결하면 삭제)
CREATE TABLE oauth2_link_requests (
    idx            BIGSERIAL PRIMARY KEY,
    user_idx       BIGINT NOT NULL REFERENCES users(idx) ON DELETE CASCADE,
    provider_idx   INT NOT NULL REFERENCES oauth2_providers(idx),
    oauth2_user_id VARCHAR(255) NOT NULL,
    token_hash     VARCHAR(64) NOT NULL UNIQUE,
    expires_at     TIMESTAMP NOT NULL,
    created_at     TIMESTAMP NOT NULL DEFAULT NOW()
);
