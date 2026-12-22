-- 재발급(rotation)으로 이 토큰을 만든 직전 토큰 (AIS-86 재사용 유예, 설계 문서 3-2의 1-1)
-- 자식이 있는 폐기 토큰은 재발급으로 폐기된 토큰이다. 유예 재발급은 직전 토큰 하나당 1회(자식 최대 2개)이고,
-- 로그아웃하면 같은 부모에서 나온 형제 토큰도 함께 폐기한다. 부모가 정리 작업으로 지워지면 NULL이 된다.
ALTER TABLE refresh_tokens
    ADD COLUMN parent_idx BIGINT REFERENCES refresh_tokens(idx) ON DELETE SET NULL;

-- 자식·형제 조회와 정리 DELETE의 ON DELETE SET NULL 참조 조회
CREATE INDEX idx_refresh_tokens_parent_idx ON refresh_tokens (parent_idx);
