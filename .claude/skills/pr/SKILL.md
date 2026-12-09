---
name: pr
description: 현재 작업 브랜치를 검증·푸시하고 PR 템플릿에 맞춰 develop 대상 Pull Request를 생성한다. 사용법 /pr [AIS-번호]
argument-hint: "[AIS-<번호>]"
disable-model-invocation: true
allowed-tools: Bash(git push -u origin HEAD), Bash(gh pr create:*), Bash(git rev-list:*), Bash(git merge-base:*)
---

# Pull Request 생성

추가 인자: $ARGUMENTS

## 절차

1. **사전 확인**
   - 현재 브랜치가 `main` 또는 `develop`이면 중단한다.
   - `git status`로 커밋하지 않은 변경이 있으면 먼저 커밋할지 묻는다. 커밋한다면 `/commit` 스킬의 규칙(Conventional Commits + `Refs: AIS-<번호>` footer)을 따른다.
   - 이 브랜치의 PR 상태를 확인한다.
     ```bash
     gh pr view --json number,state,url,title
     ```
     - `OPEN`이면 URL만 알려주고 끝낸다. (새 커밋은 push만 하면 PR에 반영된다고 안내)
     - `MERGED`/`CLOSED`이거나 PR이 없으면 계속한다. 단 `MERGED`면 이미 병합된 브랜치에 커밋을 더한 것일 수 있으니 확인받는다.

2. **develop과의 관계 확인**
   ```bash
   git fetch origin
   git rev-list --count HEAD..origin/develop   # develop에만 있는 커밋 수
   ```
   - 0보다 크면 develop이 앞서 있다고 알리고 `git rebase origin/develop`을 할지 묻는다. 사용자가 원할 때만 rebase한다. rebase 후 push가 거부되면 force push는 하지 말고 사용자에게 넘긴다. (force push는 deny 설정됨)

3. **변경 내용 파악**
   ```bash
   git log --format='%h %s%n%b' origin/develop..HEAD
   git diff --stat origin/develop...HEAD
   ```
   - 커밋 메시지와 diff를 읽고 작업 목적과 주요 변경 사항을 정리한다.
   - 아래 항목은 리뷰어가 꼭 알아야 하므로 해당하면 반드시 본문에 적는다.
     - `src/main/resources/db/migration/` 변경: 새 마이그레이션 파일명과 스키마 변경 요약
     - API 요청·응답 형식이나 경로, 에러 코드 변경 (호환되지 않으면 `BREAKING CHANGE`로 표시)
     - 새 환경변수·설정 키 (`application*.yml`)

4. **관련 이슈 결정**
   - `$ARGUMENTS`에 `AIS-<번호>`가 있으면 사용한다.
   - 없으면 브랜치명(`ais-<번호>`)이나 커밋 footer(`Refs: AIS-<번호>`)에서 찾는다.
   - 찾지 못하면 사용자에게 묻고, 이슈가 없다고 하면 `- 없음`으로 적는다.

5. **검증**
   - `./gradlew build`를 실행한다. (`spotlessCheck` + Testcontainers 테스트 포함)
   - `spotlessCheck`만 실패하면 `./gradlew spotlessApply` 후 `style` 커밋을 따로 만들지, 기존 커밋에 포함할지 묻는다.
   - Docker가 실행 중이 아니어서 테스트를 못 돌렸거나 실패했으면, 그 사실과 실패한 테스트명을 본문 테스트 항목에 그대로 적는다. 결과를 추측해 적지 않는다.
   - 큰 변경이면 PR 생성 전에 `/code-review`로 셀프 리뷰를 할지 제안한다.

6. **PR 생성**
   - 제목: Conventional Commits 형식, 72자 이내. Squash Merge 시 이 제목이 그대로 develop 커밋 제목이 된다.
     - 커밋이 하나면 그 제목을 쓴다. 여러 개면 전체를 대표하는 type/scope로 새로 쓴다.
   - 본문은 임시 파일에 작성한다. 레포 안에 파일을 만들지 않는다.
     ```bash
     BODY_FILE=$(mktemp)
     # 본문 작성 후
     git push -u origin HEAD
     gh pr create --base develop --title "<title>" --body-file "$BODY_FILE" --assignee @me
     ```
   - 본문은 `.github/pull_request_template.md`의 4개 항목을 모두 채운다. 서명·attribution 줄(예: Generated with Claude Code)은 넣지 않는다.
     ```markdown
     ## 작업 목적
     - ...

     ## 주요 변경 사항
     - ...

     ## 테스트 및 검증 결과
     - `./gradlew build` 통과 (테스트 n개) / 실패 내용
     - 수동 확인한 내용이 있으면 함께 적는다

     ## 관련 이슈
     - [AIS-<번호>](https://dkfxnqlxmrkt.atlassian.net/browse/AIS-<번호>)
     ```

7. **결과 보고**
   - PR 번호, 제목, URL을 알려준다. 병합은 하지 않는다.
   - 병합 방법을 매번 같은 문구로 안내한다. IntelliJ의 squash 제목은 고정값(`풀 리퀘스트 병합 #n`)이라 PR 제목이 반영되지 않기 때문이다.
     > 병합: `gh pr merge <번호> --squash` (권장), 또는 IntelliJ에서 squash 제목을 `<PR 제목> (#<번호>)`로 직접 입력
     > 병합 후 `/finish`로 브랜치와 Jira를 정리하세요.
   - Jira 이슈에 PR 링크 댓글을 남길지 묻고, 원하면 addOrEditJiraIssueComment로 남긴다.
