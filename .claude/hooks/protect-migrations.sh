#!/bin/sh
# PreToolUse(Edit|Write|MultiEdit) 훅
# 이미 커밋된 Flyway 마이그레이션 파일(db/migration/V*.sql) 수정을 차단한다.
# 새 마이그레이션 파일 생성은 허용한다.

INPUT=$(cat)

if command -v jq >/dev/null 2>&1; then
    FILE_PATH=$(printf '%s' "$INPUT" | jq -r '.tool_input.file_path // empty')
else
    FILE_PATH=$(printf '%s' "$INPUT" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("tool_input",{}).get("file_path",""))')
fi

case "$FILE_PATH" in
    */db/migration/V*.sql) ;;
    *) exit 0 ;;
esac

cd "${CLAUDE_PROJECT_DIR:-.}" || exit 0

# git에 추적 중인(이미 커밋된) 파일만 차단
if git ls-files --error-unmatch "$FILE_PATH" >/dev/null 2>&1; then
    echo "차단: 이미 커밋된 Flyway 마이그레이션($FILE_PATH)은 수정할 수 없습니다. 스키마 변경은 다음 버전의 새 V{n}__{설명}.sql 파일로 추가하세요." >&2
    exit 2
fi

exit 0
