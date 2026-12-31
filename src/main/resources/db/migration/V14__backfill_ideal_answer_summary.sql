-- V13 이전 문항의 모범 답안 요약을 지식 테이블에서 한 번 채운다 (AIS-104, 설계 문서 3-1의 14장). 이후 리포트는 문항의 컬럼만 읽는다.
-- 출제할 때 받은 값은 덮어쓰지 않는다. 근거가 없거나 지식 행이 없으면 NULL로 남는다.
UPDATE interview_qa_logs q
   SET ideal_answer_summary = k.answer_summary
  FROM interview_knowledge k
 WHERE k.idx = q.knowledge_idx
   AND q.ideal_answer_summary IS NULL;
