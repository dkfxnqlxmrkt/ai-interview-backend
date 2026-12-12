-- AIS-67: 리포트 점수·강약점을 필수로 한다 (설계 문서 3-2 문서 2-2, 레포 간 계약 get-report·list-sessions·get-session)
--
-- 계약은 totalScore·categoryScores(4개 값)·strengths·weaknesses를 non-null로 정했다.
-- AI Worker는 리포트를 INSERT할 때 네 컬럼을 항상 채우므로 기존 쓰기 경로는 바뀌지 않는다.
-- 기존 NULL 행은 백필하지 않는다. 운영 데이터가 아직 없고, 점수를 지어낼 수 없으므로
-- NULL 행이 있으면 마이그레이션이 실패해 사람이 확인하게 한다.

ALTER TABLE interview_reports
    ALTER COLUMN total_score SET NOT NULL,
    ALTER COLUMN category_scores SET NOT NULL,
    ALTER COLUMN strengths SET NOT NULL,
    ALTER COLUMN weaknesses SET NOT NULL;

-- JSONB 형태: NOT NULL만으로는 JSON null('null'::jsonb)이나 값이 빠진 객체를 막지 못한다.
-- categoryScores는 네 범주 모두 숫자인 객체, strengths·weaknesses는 배열이어야 한다.
-- 키가 없으면 jsonb_typeof가 NULL을 돌려줘 CHECK를 통과하므로 IS TRUE로 감싼다.
-- 점수 범위(0~100)는 AI Worker 검증(pydantic)과 계약 테스트에 맡기고 DB에서는 검사하지 않는다.
ALTER TABLE interview_reports
    ADD CONSTRAINT chk_interview_reports_category_scores CHECK ((
        jsonb_typeof(category_scores) = 'object'
        AND jsonb_typeof(category_scores -> 'expertise') = 'number'
        AND jsonb_typeof(category_scores -> 'logic') = 'number'
        AND jsonb_typeof(category_scores -> 'communication') = 'number'
        AND jsonb_typeof(category_scores -> 'attitude') = 'number'
    ) IS TRUE),
    ADD CONSTRAINT chk_interview_reports_strengths CHECK (jsonb_typeof(strengths) = 'array'),
    ADD CONSTRAINT chk_interview_reports_weaknesses CHECK (jsonb_typeof(weaknesses) = 'array');
