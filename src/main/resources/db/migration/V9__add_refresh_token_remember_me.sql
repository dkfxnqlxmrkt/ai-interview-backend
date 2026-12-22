-- 로그인 상태 유지 여부와 최대 기한 (AIS-86, 설계 문서 3-1 9절)
ALTER TABLE refresh_tokens
    ADD COLUMN remember_me    BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN max_expires_at TIMESTAMP;

-- 이전 정책(14일)으로 발급된 토큰은 유지를 고른 것으로 보고 최대 7일, 미사용 1일 이내로 줄인다.
UPDATE refresh_tokens
SET max_expires_at = LEAST(expires_at, created_at + INTERVAL '7 days'),
    expires_at     = LEAST(expires_at, created_at + INTERVAL '1 day');

ALTER TABLE refresh_tokens
    ALTER COLUMN remember_me DROP DEFAULT,
    ALTER COLUMN max_expires_at SET NOT NULL,
    ADD CONSTRAINT chk_refresh_tokens_expiry CHECK (expires_at <= max_expires_at);

-- 만료 토큰 정리 스케줄러
CREATE INDEX idx_refresh_tokens_expires_at ON refresh_tokens (expires_at);
