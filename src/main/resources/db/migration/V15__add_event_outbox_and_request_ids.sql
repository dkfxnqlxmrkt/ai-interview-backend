-- 채점·리포트 결과를 이벤트로 받는 흐름(AIS-106)의 저장 공간. 아직 쓰는 코드가 없고, 옛 Core API·AI Worker는 이 컬럼과 테이블을 모른다.

ALTER TABLE interview_qa_logs
    ADD COLUMN scoring_request_id   UUID,      -- 마지막 scoring.requested의 eventId. 늦게 온 옛 실패를 거른다
    ADD COLUMN scoring_requested_at TIMESTAMP; -- 그 요청의 시각. 면접 종료 뒤에 보낸 요청인지 구분한다

-- report.requested의 eventId. 리포트를 한 번만 요청하는 데 쓴다
ALTER TABLE interview_sessions
    ADD COLUMN report_request_id UUID;

-- 커밋과 함께 저장하고, 브로커가 받은 것을 확인한 뒤 지우는 발행 대기 메시지
CREATE TABLE event_outbox (
    idx         BIGSERIAL PRIMARY KEY,
    topic       VARCHAR(255) NOT NULL,
    message_key VARCHAR(255) NOT NULL,
    event_id    UUID NOT NULL UNIQUE,
    trace_id    VARCHAR(64) NOT NULL,
    message     TEXT NOT NULL, -- 보낼 JSON 본문. 다시 보내도 같은 내용이다
    created_at  TIMESTAMP NOT NULL DEFAULT NOW()
);
