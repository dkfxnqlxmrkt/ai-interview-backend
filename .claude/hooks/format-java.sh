#!/bin/sh
# PostToolUse(Edit|Write|MultiEdit) 훅
# Claude가 수정한 Java 파일 하나만 Spotless(palantir-java-format)로 즉시 포맷한다.
# 포맷 실패(대부분 문법 오류) 시 exit 2로 오류 내용을 Claude에게 전달한다.

INPUT=$(cat)

if command -v jq >/dev/null 2>&1; then
    FILE_PATH=$(printf '%s' "$INPUT" | jq -r '.tool_input.file_path // empty')
else
    FILE_PATH=$(printf '%s' "$INPUT" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("tool_input",{}).get("file_path",""))')
fi

case "$FILE_PATH" in
    */src/main/java/*.java|*/src/test/java/*.java) ;;
    *) exit 0 ;;
esac

[ -f "$FILE_PATH" ] || exit 0
cd "${CLAUDE_PROJECT_DIR:-.}" || exit 0

if ! OUTPUT=$(./gradlew spotlessApply -q "-PspotlessIdeHook=$FILE_PATH" 2>&1); then
    echo "Spotless 포맷 실패: $FILE_PATH" >&2
    # 스택 트레이스와 Gradle 안내 문구를 빼고 실제 오류만 전달
    printf '%s\n' "$OUTPUT" | grep -E "error:|found problem|What went wrong" -A1 | grep -vE '^\s+at |^--$' | head -10 >&2
    exit 2
fi

exit 0
