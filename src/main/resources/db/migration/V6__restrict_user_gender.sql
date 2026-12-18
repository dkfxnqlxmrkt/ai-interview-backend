-- AIS-66: 성별 허용 값을 'M'·'F'로 제한한다 (설계 문서 3-2 문서 1-5, 레포 간 계약 rest/users/me.response)
--
-- 이전 계약은 "최대 10자 문자열"뿐이라 다른 값이 들어 있을 수 있다.
-- 허용 값 밖의 값은 뜻을 알 수 없어 다른 값으로 바꾸지 않고 NULL(미입력)로 지운다.
-- NULL은 미입력이라 계속 허용한다. (CHECK는 NULL이면 통과)
UPDATE users SET gender = NULL WHERE gender NOT IN ('M', 'F');

ALTER TABLE users
    ADD CONSTRAINT chk_users_gender CHECK (gender IN ('M', 'F'));
