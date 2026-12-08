# CLAUDE.md

AI 면접 시스템의 Spring Boot 백엔드 레포지토리. (멀티레포 구성: AI Worker(FastAPI), React 프론트엔드는 별도 레포)

## 기술 스택

- Java 25, Spring Boot 4.2, Gradle 9 (Wrapper 사용)
- Spring Web MVC, Data JPA, Validation, Actuator, Lombok
- PostgreSQL + pgvector, Flyway 마이그레이션
- 예정: Kafka(이벤트 파이프라인), Spring Security(JWT, Google OAuth 2.0), SSE 알림

## 주요 명령어

```bash
./gradlew build          # 빌드 + 테스트
./gradlew test           # 테스트
./gradlew test --tests '*ClassName*'   # 단일 테스트
./gradlew bootRun --args='--spring.profiles.active=local'   # 로컬 실행 (DB_PASSWORD 환경변수 필요)
```

- 테스트: Docker만 실행 중이면 된다. Testcontainers가 `pgvector/pgvector:pg17` 컨테이너를 띄우고 Flyway 마이그레이션까지 적용한다. 로컬 DB나 프로필 지정은 필요 없다.
  - DB가 필요한 `@SpringBootTest`/`@DataJpaTest`는 `@Import(TestcontainersConfiguration.class)`를 붙인다.
- 로컬 실행: `local` 프로필 + `localhost:5432` PostgreSQL(`ai-interview-infra`의 docker compose) 필요. DB 접속 정보는 `application-local.yml`에만 있다.

## 프로젝트 구조

- 기본 패키지: `com.aiinterview.aiinterviewbackend`
- 설정: `src/main/resources/application.yml`, `application-local.yml`
- DB 마이그레이션: `src/main/resources/db/migration/V{n}__{설명}.sql`

## 개발 규칙

### DB / JPA
- 스키마 변경은 반드시 새 Flyway 마이그레이션 파일로 추가한다. 이미 적용된 `V*.sql`은 수정하지 않는다.
- `ddl-auto: validate`이므로 엔티티와 마이그레이션 스키마가 일치해야 한다.
- `open-in-view: false` — 지연 로딩은 트랜잭션(서비스 계층) 안에서 처리한다.

### 보안
- 비밀번호, API Key, Secret 등은 커밋하지 않는다. `${ENV_VAR}` 형태로 주입한다.
- `.env`, `application-secret*.yml` 등 민감 파일을 읽거나 커밋하지 않는다.

## Git 워크플로

Git 규칙은 아래 문서를 따른다. (규칙 원본은 Confluence, 레포 내 요약은 CONTRIBUTING.md — 이 파일에 중복 작성하지 않는다.)

@CONTRIBUTING.md

Claude Code 작업 시 추가 사항:

- 커밋은 `git commit -m`/`-F`로 작성하므로 `.gitmessage.txt` 템플릿이 적용되지 않는다. 위 Commit Convention의 body/footer 형식을 직접 따른다.
- `commit-msg` 훅에서 커밋이 거부되면 메시지를 고쳐 다시 커밋한다. `--no-verify`로 우회하지 않는다.
- `gh pr create`는 PR 템플릿을 자동 적용하지 않으므로 템플릿 항목을 직접 채운다. → `/pr` 스킬 사용
- 이슈 작업 시작은 `/start AIS-n` 스킬을 사용한다.
- Java 파일을 수정하면 PostToolUse 훅이 해당 파일을 Spotless로 자동 포맷한다. 따로 포맷하지 않아도 되며, 훅이 포맷 실패를 보고하면 대부분 문법 오류이므로 해당 위치를 고친다.
- 훅이 파일을 다시 쓰므로, 같은 파일을 이어서 수정할 때는 최신 내용을 다시 읽고 수정한다.

## 이슈 관리

- Jira 프로젝트 / Confluence 스페이스: **AIS (AI 면접 시스템)** 만 참고한다.
