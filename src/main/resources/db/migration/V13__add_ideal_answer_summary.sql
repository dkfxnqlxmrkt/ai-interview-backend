-- 출제할 때 AI Worker에서 받은 모범 답안 요약 (AIS-104, 설계 문서 3-1의 14-1). 근거나 요약이 없으면 NULL
-- 이 컬럼이 생기기 전의 문항도 NULL이다. 리포트 조회를 이 컬럼으로 바꿀 때 채운다.
ALTER TABLE interview_qa_logs ADD COLUMN ideal_answer_summary TEXT;
