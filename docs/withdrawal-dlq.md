# 탈퇴 소식 DLQ 수동 처리

`user.withdrawn.dlq`에 소식이 있으면 **탈퇴한 회원의 면접 기록이 아직 남아 있다**는 뜻이다. 자동으로 처리하지 않으므로 사람이 아래 순서로 처리한다. (AIS-99, 설계 문서 3-3의 3장)

## 소식이 DLQ까지 오는 길

| 토픽 | 읽는 그룹 | 실패하면 |
| --- | --- | --- |
| `user.withdrawn` | `interview-withdrawal` | 한 번만 시도한다. 처리 실패는 `user.withdrawn.retry`로, 형식 오류는 바로 DLQ로 옮긴다 |
| `user.withdrawn.retry` | `interview-withdrawal-retry` | 1초부터 두 배씩, 최대 1분 간격으로 다시 시도한다. 처음 실패한 때부터 24시간이 지나면 DLQ로 옮긴다 |
| `user.withdrawn.dlq` | 없음 | 아래 절차로 처리한다 |

- `user.withdrawn`은 계정 서비스(`ai-interview-account`)가 선언하고 발행한다. 나머지 두 토픽은 이 레포가 선언한다.
- 간격과 제한 시간은 `application.yml`의 `app.interview.withdrawal-retry.max-interval`·`timeout`이다.
- 세 토픽은 보관 기간이 무제한이라 처리할 때까지 지워지지 않는다. 처리한 소식도 남으므로, 어디까지 처리했는지는 `interview-withdrawal-dlq` 그룹의 offset으로 표시한다.
- 같은 소식을 여러 번 처리해도 결과가 같다. 처리했는지 헷갈리면 다시 보내도 된다.

DLQ 메시지의 헤더:

| 헤더 | 값 |
| --- | --- |
| `X-Dlq-Reason` | `INVALID_FORMAT`(형식 오류) 또는 `RETRY_TIMEOUT`(재시도 제한 시간 초과) |
| `X-Dlq-Exception` | 원인 예외의 클래스 이름 |
| `X-First-Failed-At` | 처음 실패한 시각(UTC). 재시도 토픽을 거친 소식에만 있다 |
| `X-Retry-Count` | 재시도 토픽에서 시도한 횟수. Pod가 재시작되면 다시 센다 |
| `X-Trace-Id` `X-Event-Id` | 원래 소식의 값 |

## 준비

아래 함수를 셸에 붙여 넣는다. (k3d·k3s 기준)

```bash
kf() { kubectl -n data exec -i kafka-0 -- "/opt/kafka/bin/$1" --bootstrap-server localhost:9092 "${@:2}"; }
db() { kubectl -n data exec -i postgresql-0 -- psql -U ai_interview -d ai_interview -X -c "$1"; }
account_db() { kubectl -n data exec -i postgresql-0 -- psql -U ai_interview -d ai_interview_account -X -c "$1"; }
```

infra compose에서는 `kubectl -n data exec -i kafka-0 --`를 `docker exec -i ai-interview-kafka`로, `kubectl -n data exec -i postgresql-0 --`를 `docker exec -i ai-interview-postgres`로 바꾼다.

## 1. 처리하지 않은 소식이 있는지 본다

```bash
kf kafka-consumer-groups.sh --group interview-withdrawal-dlq --describe
```

`LAG`이 1 이상인 파티션에 처리하지 않은 소식이 있고, `CURRENT-OFFSET`이 다음에 처리할 위치다. 모두 0이면 할 일이 없다.

`Consumer group 'interview-withdrawal-dlq' does not exist`가 나오면 그룹을 만들고 다시 본다.

```bash
kf kafka-consumer-groups.sh --group interview-withdrawal-dlq --topic user.withdrawn.dlq --reset-offsets --to-earliest --execute
```

- **그룹이 이미 있을 때는 이 명령을 쓰지 않는다.** 처리한 위치가 처음으로 돌아간다.
- 이 그룹에는 접속하는 Consumer가 없어서, 마지막으로 offset을 옮긴 뒤 브로커의 `offsets.retention.minutes`(기본 7일)가 지나면 그룹이 사라진다. 다시 만들면 전에 처리한 소식도 `LAG`에 잡힌다. 2번에서 회원 번호를 보고 4번 조회로 이미 처리한 소식인지 확인한 뒤 5번으로 넘긴다.

## 2. 원인을 찾는다

소식을 하나씩 본다. `P`와 `O`는 1번에서 본 `PARTITION`과 `CURRENT-OFFSET`이다.

```bash
P=0 O=0
kf kafka-console-consumer.sh --topic user.withdrawn.dlq --partition $P --offset $O --max-messages 1 --timeout-ms 10000 \
  --property print.partition=true --property print.offset=true --property print.headers=true --property print.key=true
```

한 줄에 파티션, offset, 헤더, 키, 본문이 탭으로 나뉘어 나온다. 키가 회원 번호다. 본문이 깨졌어도 키로 회원을 알 수 있다.

예외 메시지와 스택 트레이스는 `ERROR` 로그에 있다. 헤더의 `X-Trace-Id`로 찾는다.

```bash
kubectl -n app logs deploy/backend --since=48h | grep '"dlqTopic":"user.withdrawn.dlq"' | grep '<X-Trace-Id 값>'
```

Pod가 바뀌어 로그가 없으면 헤더의 `X-Dlq-Exception`과 본문으로 판단한다.

- `RETRY_TIMEOUT`: 소식은 맞는데 처리가 24시간 동안 실패했다. DB 장애, 스키마·코드 문제를 찾는다.
- `INVALID_FORMAT`: 본문이 계약(`src/test/resources/contracts/events/user.withdrawn.schema.json`)과 다르거나, 우리 형식 확인 코드가 틀렸다. 본문을 계약과 비교해 어느 쪽인지 정한다.

## 3. 고치고 다시 보낸다

원인을 먼저 없앤다. 그대로 다시 보내면 다시 DLQ로 온다. 보내는 곳은 언제나 **원래 토픽 `user.withdrawn`** 이다. 알림 서비스도 이 토픽을 읽지만, 같은 탈퇴 소식을 다시 받아도 그 회원의 열린 SSE 연결을 닫을 뿐이다.

헤더는 `X-Trace-Id`·`X-Event-Id`·`X-Retry-Count` 세 개만 넣는다. `X-First-Failed-At`과 `X-Dlq-*`는 옮기지 않는다.

**코드나 환경이 문제였으면** 고쳐서 배포한 뒤, 2번에서 본 값을 그대로 넣어 같은 소식을 보낸다.

```bash
USER_ID='<키>'
TRACE_ID='<X-Trace-Id>'
EVENT_ID='<X-Event-Id>'
BODY='<본문 전체>'
```

**소식이 틀렸으면** 올바른 소식을 새로 만든다. 회원 번호는 키에서 가져온다. 키도 믿을 수 없으면 `traceId`로 계정 서비스의 탈퇴 요청 로그(`kubectl -n app logs deploy/account`의 `User withdrawn. userId=`)를 찾아 확인한다. 확인하지 못한 번호로는 보내지 않는다. **그 회원의 면접 기록이 지워지고 되돌릴 수 없다.**

```bash
USER_ID='<회원 번호>'
TRACE_ID=$(openssl rand -hex 8)
EVENT_ID=$(uuidgen)
BODY=$(printf '{"eventId":"%s","traceId":"%s","eventType":"USER_WITHDRAWN","occurredAt":"%s","payload":{"userId":%s}}' \
  "$EVENT_ID" "$TRACE_ID" "$(TZ=Asia/Seoul date +%Y-%m-%dT%H:%M:%S.%3N%:z)" "$USER_ID")
```

보내기 전에 정말 탈퇴한 회원인지 계정 서비스의 DB에서 확인한다. 0이어야 한다.

```bash
account_db "SELECT count(*) FROM users WHERE idx = $USER_ID"
```

두 경우 모두 아래 명령으로 보낸다. 본문은 한 줄이어야 한다.

```bash
printf 'X-Trace-Id:%s,X-Event-Id:%s,X-Retry-Count:0\t%s\t%s\n' "$TRACE_ID" "$EVENT_ID" "$USER_ID" "$BODY" |
  kf kafka-console-producer.sh --topic user.withdrawn --producer-property acks=all \
    --property parse.headers=true --property parse.key=true
```

## 4. 결과를 확인한다

```bash
db "SELECT (SELECT count(*) FROM withdrawn_users WHERE user_idx = $USER_ID) AS withdrawn,
           (SELECT count(*) FROM interview_sessions WHERE user_idx = $USER_ID) AS interviews"
```

`withdrawn`이 1, `interviews`가 0이면 끝났다. 아니면 1번 명령으로 DLQ에 다시 왔는지 보고, `interview-withdrawal-retry` 그룹의 `LAG`으로 재시도 중인지 본다.

## 5. 처리한 위치로 offset을 옮긴다

4번을 확인한 뒤에만 옮긴다. 파티션 `P`에서 `O`까지 처리했으므로 `O + 1`로 옮긴다.

```bash
kf kafka-consumer-groups.sh --group interview-withdrawal-dlq --topic user.withdrawn.dlq:$P --reset-offsets --to-offset $((O + 1)) --execute
```

한 파티션에서는 앞에서부터 차례로 처리한다. 뒤의 것을 먼저 처리하고 offset을 옮기면 앞의 소식이 처리한 것으로 보인다. 1번으로 돌아가 `LAG`이 모두 0이 될 때까지 반복한다.
