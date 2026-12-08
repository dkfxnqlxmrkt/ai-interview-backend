-- AIS-17: JWT Refresh Token 저장, OAuth2 로그인 일회용 코드, 소셜 계정 식별자 유니크 제약

-- Refresh Token (원문 대신 SHA-256 해시 저장, 재발급 시 교체·폐기)
CREATE TABLE refresh_tokens (
    idx        BIGSERIAL PRIMARY KEY,
    user_idx   BIGINT NOT NULL REFERENCES users(idx) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    revoked_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_refresh_tokens_user_idx ON refresh_tokens (user_idx);

-- OAuth2 로그인 성공 후 프론트엔드가 토큰으로 교환하는 일회용 코드 (짧은 만료, 사용 즉시 삭제)
CREATE TABLE oauth2_authorization_codes (
    idx        BIGSERIAL PRIMARY KEY,
    user_idx   BIGINT NOT NULL REFERENCES users(idx) ON DELETE CASCADE,
    code_hash  VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- 같은 소셜 계정이 여러 사용자에 연결되지 않도록 보장 (로그인 시 조회 기준)
ALTER TABLE user_oauth_connections
    ADD CONSTRAINT uq_provider_oauth2_user UNIQUE (provider_idx, oauth2_user_id);
