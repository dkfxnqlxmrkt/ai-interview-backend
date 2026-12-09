-- AIS-18: 면접 진행·분석에 필요한 컬럼과 인덱스 (설계 문서 3-1 §5)

-- 면접 종료(분석 요청) 시각. finish 재호출 판단과 분석 타임아웃(10분) 기준
ALTER TABLE interview_sessions ADD COLUMN finished_at TIMESTAMP;

-- 질문의 근거가 된 interview_knowledge.idx. 데이터 파이프라인이 지식 테이블을 TRUNCATE 후 재적재하므로 FK는 두지 않는다.
ALTER TABLE interview_qa_logs ADD COLUMN knowledge_idx BIGINT;

-- 범주별 점수 {expertise, logic, communication, attitude}
ALTER TABLE interview_reports ADD COLUMN category_scores JSONB;

-- 내 면접 이력 조회 (생성일 내림차순)
CREATE INDEX idx_interview_sessions_user_created ON interview_sessions (user_idx, created_at DESC);

-- 분석 타임아웃 스케줄러 조회
CREATE INDEX idx_interview_sessions_analyzing ON interview_sessions (finished_at) WHERE status = 'ANALYZING';
