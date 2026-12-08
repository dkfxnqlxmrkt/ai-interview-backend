---
name: pr
description: 현재 작업 브랜치를 푸시하고 PR 템플릿에 맞춰 develop 대상 Pull Request를 생성한다. 사용법 /pr [AIS-번호]
argument-hint: "[AIS-<번호>]"
disable-model-invocation: true
---

# Pull Request 생성

추가 인자: $ARGUMENTS

## 절차

1. **사전 확인**
   - 현재 브랜치가 `main` 또는 `develop`이면 중단한다.
   - `git status`로 커밋하지 않은 변경이 있으면 사용자에게 먼저 커밋할지 묻는다.
   - 이미 열린 PR이 있는지 `gh pr view`로 확인한다. 있으면 URL만 알려주고 끝낸다.

2. **변경 내용 파악**
   ```bash
   git fetch origin
   git log --oneline origin/develop..HEAD
   git diff --stat origin/develop...HEAD
   ```
   - 커밋 메시지와 diff를 읽고 작업 목적과 주요 변경 사항을 정리한다.

3. **관련 이슈 결정**
   - `$ARGUMENTS`에 `AIS-<번호>`가 있으면 사용한다.
   - 없으면 브랜치명(`ais-<번호>`)이나 커밋 footer(`Refs: AIS-<번호>`)에서 찾는다.
   - 찾지 못하면 사용자에게 묻고, 이슈가 없다고 하면 `- 없음`으로 적는다.

4. **검증**
   - `./gradlew build`를 실행한다. 실패하거나 실행할 수 없으면(예: DB 미기동) 그 사실을 본문의 테스트 항목에 그대로 적는다. 결과를 추측해 적지 않는다.

5. **PR 생성**
   - `.github/pull_request_template.md`의 4개 항목을 모두 채운다.
   - 제목은 Conventional Commits 형식으로 작성한다. (커밋이 하나면 그 제목을 사용)
   ```bash
   git push -u origin HEAD
   gh pr create --base develop --title "<title>" --body-file <본문 파일>
   ```
   - 본문 형식:
     ```markdown
     ## 작업 목적
     - ...

     ## 주요 변경 사항
     - ...

     ## 테스트 및 검증 결과
     - ...

     ## 관련 이슈
     - AIS-<번호>
     ```

6. **결과 보고**
   - PR URL과 제목을 알려준다. 병합은 하지 않는다. (develop 대상은 Squash Merge 권장)
