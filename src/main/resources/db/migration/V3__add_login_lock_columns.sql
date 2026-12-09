-- AIS-35: 일반 로그인 연속 실패 잠금 (N회 연속 실패 시 잠금, 일정 시간 후 자동 해제 또는 관리자 해제)
ALTER TABLE user_credentials
    ADD COLUMN failed_login_count INT NOT NULL DEFAULT 0,
    ADD COLUMN locked_at          TIMESTAMP;
