-- 계정 테이블 삭제 (AIS-101, 설계 문서 2-1의 5-5). 회원 데이터의 주인은 ai-interview-account의 데이터베이스다.

-- 보내지 못한 탈퇴 소식이 있으면 지우지 않고 실패한다. 지우면 탈퇴한 회원의 면접 기록이 남는다.
-- 확인한 뒤 새 소식이 들어오지 못하게 먼저 잠근다.
LOCK TABLE user_withdrawn_outbox IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM user_withdrawn_outbox) THEN
        RAISE EXCEPTION 'user_withdrawn_outbox에 보내지 못한 탈퇴 소식이 있어 계정 테이블을 지우지 않는다. 소식을 모두 보낸 뒤 다시 실행한다.';
    END IF;
END $$;

-- 서로 외래 키로 이어진 테이블이라 한 번에 지운다. 다른 테이블이 참조하고 있으면 실패한다(CASCADE를 쓰지 않는다).
DROP TABLE
    user_withdrawn_outbox,
    oauth2_link_requests,
    email_verifications,
    oauth2_authorization_codes,
    refresh_tokens,
    user_oauth_connections,
    oauth2_providers,
    user_credentials,
    users;
