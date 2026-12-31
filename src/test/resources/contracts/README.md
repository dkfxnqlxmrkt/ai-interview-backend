# 레포 간 계약 (JSON Schema)

backend(면접)·account·worker·notification·frontend가 주고받는 형식의 **기계 검증용 원본**이다. 내용의 원본은 Confluence AIS 스페이스 문서(3-2 REST·SSE API, 3-3 Kafka 이벤트)이고, 이 폴더는 그것을 JSON Schema(draft 2020-12)와 예시로 옮긴 것이다.

- backend: `./gradlew build`(테스트)에서 이 폴더로 자기가 만드는 것(발행 이벤트, AI Worker 요청, 면접 REST 응답)과 받는 것(AI Worker 응답, `user.withdrawn`, `scoring.finished`, `report.finished`)을 검증한다. 계정 API 응답과 SSE data는 만들거나 받지 않으므로 예시가 스키마에 맞는지만 확인한다.
- account(`ai-interview-account`): 만드는 것(계정 REST 응답, 연락처 응답, `user.withdrawn`, 공통 오류 응답)을 검증한다.
- notification(`ai-interview-notification`): 받는 것(`report.generated`, `user.withdrawn`, 연락처 응답)과 만드는 것(SSE data, 공통 오류 응답)을 검증한다.
- account·worker·notification·frontend: CI에서 backend `develop`의 이 폴더를 sparse checkout해(`src/test/resources/contracts`) 같은 스키마로 검증한다. 폴더를 받지 못하면 CI가 실패해야 한다(건너뛰지 않음).

## 구조

```
contracts/
  events/<topic>.schema.json                 Kafka 본문(공통 봉투 + payload). answer.submitted, interview.completed, report.generated, user.withdrawn, scoring.requested·finished, report.requested·finished
  events/examples/<topic>[--<분기>].json
  ai-worker/<operation>.<request|response>.schema.json   POST /ai/v1/questions/first·next, 오류 응답(error.response)
  ai-worker/examples/<operation>.<request|response>[--<분기>].json
  rest/<영역>/<operation>.response.schema.json  frontend가 호출하는 REST 응답 (auth, users, interviews), 공통 오류(common/error)
  rest/<영역>/sse-<event>.data.schema.json      SSE 이벤트 data (notifications: CONNECTED, REPORT_READY, REPORT_FAILED)
  rest/examples/<영역>/<이름>[--<분기>].json
  internal/<영역>/<operation>.response.schema.json   서비스끼리만 부르는 내부 REST 응답 (users). frontend 계약이 아니라 rest/와 나눈다
  internal/examples/<영역>/<이름>[--<분기>].json
```

- **예시 → 스키마 규칙:** `<영역>/examples/<경로>/<이름>[--<분기>].json`의 스키마는 `<영역>/<경로>/<이름>.schema.json`이다. 예: `events/examples/report.generated--failed.json` → `events/report.generated.schema.json`, `rest/examples/interviews/get-session.response--analyzing.json` → `rest/interviews/get-session.response.schema.json`.
- 모든 예시는 자기 스키마에 맞아야 하고, 모든 스키마에는 예시가 하나 이상 있어야 한다(backend `ContractExamplesTest`).
- 각 스키마의 `x-source`에 기준으로 삼은 Confluence 절과, 그 형식을 만들거나 받는 레포·클래스가 있다. `backend`는 이 레포다.
- 스키마는 파일마다 독립적이다(`$ref`로 다른 파일을 참조하지 않는다). 검증기에 파일 하나만 읽히면 된다.

| 파일 | 대상 | 방향 |
| --- | --- | --- |
| `events/answer.submitted.schema.json` | Kafka `answer.submitted` 값 | backend → worker |
| `events/interview.completed.schema.json` | Kafka `interview.completed` 값 | backend → worker |
| `events/report.generated.schema.json` | Kafka `report.generated` 값 | worker·backend(분석 타임아웃 `FAILED`) → notification |
| `events/scoring.requested.schema.json` | Kafka `scoring.requested` 값 (backend `app.interview.event-flow-enabled`를 켜면 `answer.submitted` 대신 발행) | backend → worker |
| `events/scoring.finished.schema.json` | Kafka `scoring.finished` 값 | worker → backend |
| `events/report.requested.schema.json` | Kafka `report.requested` 값 (backend `app.interview.event-flow-enabled`를 켜면 `interview.completed` 대신 발행) | backend → worker |
| `events/report.finished.schema.json` | Kafka `report.finished` 값 | worker → backend |
| `events/user.withdrawn.schema.json` | Kafka `user.withdrawn` 값 | account → backend, notification |
| `ai-worker/questions-first.request/response` | `POST /ai/v1/questions/first` | backend → worker / worker → backend |
| `ai-worker/questions-next.request/response` | `POST /ai/v1/questions/next` | backend → worker / worker → backend |
| `ai-worker/error.response` | AI Worker 4xx·5xx 본문 | worker → backend (backend는 본문을 읽지 않음) |
| `rest/auth/token.response` | login·refresh·oauth2/token·oauth2/link 200 본문. Refresh Token은 본문에 없고 `Set-Cookie: ais_refresh_token`(HttpOnly)으로만 준다(3-2 문서 1-1, 헤더라 스키마 밖) | account → frontend |
| `rest/auth/signup.response` | signup 201 | account → frontend |
| `rest/auth/login-id-recovery.response` | `POST /api/v1/auth/login-id-recovery/confirm` 200 | account → frontend |
| `rest/users/me.response` | `GET`·`PATCH /api/v1/users/me` 200 | account → frontend |
| `rest/interviews/create-session.response` | `POST /api/v1/interviews/sessions` 201 | backend → frontend |
| `rest/interviews/next-question.response` | `POST .../questions/next` 200 | backend → frontend |
| `rest/interviews/finish.response` | `POST .../finish` 202 | backend → frontend |
| `rest/interviews/list-sessions.response` | `GET /api/v1/interviews/sessions` 200 | backend → frontend |
| `rest/interviews/get-session.response` | `GET .../{sessionId}` 200 | backend → frontend |
| `rest/interviews/get-report.response` | `GET .../{sessionId}/report` 200 | backend → frontend |
| `rest/notifications/sse-*.data` | SSE `CONNECTED`·`REPORT_READY`·`REPORT_FAILED` data | notification → frontend |
| `rest/common/error.response` | 모든 `/api/**` 오류 응답(`/internal/**`도 같은 형식) | backend·account·notification → frontend |
| `internal/users/contact.response` | `GET /internal/v1/users/{userId}/contact` 200 | account → notification |

본문이 없는 응답(답변 제출 202, 로그아웃 204, 가입 인증 코드 발송·확인 204, 아이디 찾기 코드 요청 204, 비밀번호 재설정 요청·확인·완료 204, 비밀번호 변경 204, 회원 탈퇴 204)은 스키마가 없다. 헤더는 스키마로 검증하지 않는다. `429 EMAIL_VERIFICATION_TOO_FREQUENT`는 재발송까지 남은 초를 `Retry-After` 헤더(정수 초, CORS 노출)로 준다(3-2 문서 1-6).

## 스키마 규칙

- **추가 필드 금지:** 모든 객체가 `additionalProperties: false`다. 필드를 추가하는 것도 계약 변경이다(아래 순서로 바꾼다).
- **필수:** 키는 모두 `required`다. 값이 없을 수 있는 필드는 키를 빼지 않고 `null`로 보낸다(`["string", "null"]` 등). 예외: 공통 오류의 `fieldErrors`는 `INVALID_INPUT`일 때만 키가 있다. `report.requested`의 `intentCounts`·`emotionCounts`는 개수가 0인 분류의 키를 빼도 된다.
- **enum:** `occupation`(BM·SM·PS·RND·ICT·ARD·MM), `experience`(NEW·EXPERIENCED), `questionType`(MAIN·FOLLOW_UP), 세션 `status`(IN_PROGRESS·ANALYZING·COMPLETED·FAILED·NO_ANSWER·ABANDONED. `NO_ANSWER`는 내용이 있는 답변 없이 종료된 최종 상태, `ABANDONED`는 시작한 지 24시간이 지난 `IN_PROGRESS` 세션을 조회 시점에 계산한 값(DB에는 저장하지 않음)이다. 둘 다 세션 생성 응답에는 나오지 않아 `create-session`에는 없다), `analysisStatus`(PENDING·ANALYZING·COMPLETED·FAILED·SKIPPED), `report.generated`·`scoring.finished`·`report.finished` `status`(COMPLETED·FAILED), 답변 태그 분류(의도 technology·attitude·background·personality·etc, 감정 positive·negative·neutral), 오류 `code`.
- **시각:** Kafka `occurredAt`·오류 `timestamp`는 오프셋을 포함한 ISO-8601(`2026-12-03T11:30:00.123+09:00`, `Z`도 허용)이고 오프셋이 없으면 위반이다. REST의 `createdAt` 등은 오프셋 없는 LocalDateTime(`2026-12-03T11:20:00`, 소수 초 선택)이다. 날짜는 `YYYY-MM-DD`.
- `format`(`uuid`, `date-time`)과 같은 내용을 `pattern`으로도 적었다. 검증기가 `format`을 검사하지 않아도 같은 결과가 나온다.
- 조건부 규칙: `report.generated`는 `COMPLETED`면 `reportId`·`totalScore`가 값, `FAILED`면 둘 다 `null`이다. `scoring.finished`·`report.finished`는 `COMPLETED`면 결과 값이 모두 있고, `FAILED`면 키는 있되 모두 `null`이다. 오류 응답에 `fieldErrors`가 있으면 `code`는 `INVALID_INPUT`이다.
- 스키마로 표현하지 않는 동작 규칙(꼬리질문 연속 1회, SKIPPED 문항 점수 null 등)은 원본 문서를 따른다.

## 바꿀 때 순서

1. Confluence 원본 문서(3-2·3-3)를 고친다.
2. backend: 이 폴더의 스키마·예시와 코드를 함께 바꾸고 `./gradlew build`를 통과시킨 뒤 `develop`에 병합한다.
3. 소비·제공 레포(account·worker·notification·frontend): 다음 CI부터 새 계약으로 검증되므로 그에 맞춰 코드·목 데이터를 고친다.

호환되지 않는 변경(필드 삭제·이름 변경·타입 변경·enum 값 삭제)은 소비 레포 CI를 바로 깨뜨린다. 소비 레포를 먼저 양쪽 형식에 견디게 하거나, 같은 시점에 함께 병합한다.
