---
name: start
description: Jira AIS 이슈 작업을 시작한다. 이슈 내용을 확인하고 develop 최신화 후 규칙에 맞는 작업 브랜치를 생성한다. 사용법 /start AIS-19
argument-hint: AIS-<번호>
disable-model-invocation: true
---

# Jira 이슈 작업 시작

대상 이슈: $ARGUMENTS

## 절차

1. **이슈 확인**
   - `$ARGUMENTS`가 `AIS-<번호>` 형식이 아니면 이슈 키를 물어보고 멈춘다.
   - Atlassian MCP로 이슈를 조회한다. (cloudId: `f5461b81-bba9-46ec-99f0-135d53349543`, 프로젝트 AIS만 대상)
   - 제목, 설명, 상태, 상위 에픽을 요약해 보여준다.

2. **작업 트리 확인**
   - `git status`로 커밋하지 않은 변경이 있으면 진행하지 말고 사용자에게 처리 방법을 묻는다.

3. **develop 최신화**
   ```bash
   git switch develop
   git pull --ff-only
   ```

4. **브랜치 생성**
   - 브랜치 유형은 이슈 성격으로 정한다: 신규 기능 `feature/`, 버그 `fix/`, 설정·유지보수 `chore/`.
   - 이름 형식: `<type>/ais-<번호>-<영문-요약>` (영문 소문자, 하이픈 구분, 요약은 2~5 단어)
   - 예: `feature/ais-19-kafka-producer`
   - 유형이나 이름이 애매하면 후보를 제시하고 확인받는다.
   ```bash
   git switch -c <branch>
   ```

5. **결과 보고**
   - 생성한 브랜치명, 이슈 요약, 이슈 설명 기준의 작업 범위를 정리해 보여준다.
   - Jira 이슈 상태 변경(예: 진행 중)은 사용자가 요청한 경우에만 한다.
