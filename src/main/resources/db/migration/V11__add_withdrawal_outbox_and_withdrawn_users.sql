-- 회원과 면접의 직접 연결을 끊는다 (AIS-99, 설계 문서 2-1의 5-5). 둘은 Kafka user.withdrawn으로만 이어진다.

-- 회원 쪽: 회원 삭제와 같은 트랜잭션으로 저장하고, 브로커가 받은 것을 확인한 뒤 지운다. 비어 있으면 보낼 소식이 없다.
CREATE TABLE user_withdrawn_outbox (
    idx        BIGSERIAL PRIMARY KEY,
    event_id   UUID NOT NULL UNIQUE,
    trace_id   VARCHAR(64) NOT NULL,
    user_idx   BIGINT NOT NULL, -- 메시지 키. 이미 지워진 회원이라 외래 키가 없다
    message    TEXT NOT NULL,   -- 보낼 JSON 본문. 다시 보내도 같은 내용이다
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- 면접 쪽: 탈퇴한 회원 번호. 남은 Access Token으로 면접을 시작하지 못하게 막는다. 회원 번호는 다시 쓰이지 않는다.
CREATE TABLE withdrawn_users (
    user_idx   BIGINT PRIMARY KEY,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

ALTER TABLE interview_sessions
    DROP CONSTRAINT interview_sessions_user_idx_fkey;
