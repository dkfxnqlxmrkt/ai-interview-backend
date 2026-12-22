-- 재발급(rotation)으로 교체한 다음 토큰 (AIS-86 재사용 유예, 설계 문서 3-2의 1-1)
-- 값이 있으면 재발급으로 폐기된 토큰이다. 로그아웃·비밀번호 변경·재사용 탐지로 폐기된 토큰은 NULL이다.
-- 다음 토큰이 정리 작업으로 지워지면 NULL이 되어 유예 대상에서 빠진다.
ALTER TABLE refresh_tokens
    ADD COLUMN replaced_by_idx BIGINT REFERENCES refresh_tokens(idx) ON DELETE SET NULL;

-- 정리 작업의 DELETE가 참조 행을 찾을 때 쓴다(ON DELETE SET NULL)
CREATE INDEX idx_refresh_tokens_replaced_by_idx ON refresh_tokens (replaced_by_idx);
