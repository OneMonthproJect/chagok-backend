#!/usr/bin/env bash
# GitHub Actions 최소 권한 검사 (세 레포 공통 — 세 레포의 이 파일을 같게 유지, D-97 S3, chagok-docs#318).
# 사용: bash .github/scripts/workflow-permissions.sh [워크플로 폴더, 기본 .github/workflows]
# 막는 것:
#   1) 최상단 permissions: 가 없는 워크플로 (없으면 저장소 기본 권한을 받는다 — 기본이 read여도 설정이 바뀌면 넓어짐)
#   2) write-all / read-all 같은 통째 권한 (따옴표·끝 주석 표기 포함)
#   3) pull_request_target 워크플로에서 actions/checkout (쓰기 권한·비밀값이 있는 문맥에서 PR 코드를 받는 위험한 조합)
#      on: 의 한 줄·목록·블록 표기와 따옴표 붙은 uses: 도 잡는다. 주석 줄은 보지 않는다
# 알리는 것(경고): GITHUB_TOKEN 밖의 secrets 사용 — 이름만 찍고, 필요한 작업에만 쓰는지 리뷰에서 확인한다.
# 자동으로 볼 수 있는 형태만 본다. 여기서 통과해도 권한이 최소라는 보장은 아니다(작업별 권한은 리뷰).
set -uo pipefail
DIR="${1:-.github/workflows}"
fail=0
shopt -s nullglob
files=("$DIR"/*.yml "$DIR"/*.yaml)
if [ ${#files[@]} -eq 0 ]; then
  echo "::error::워크플로 파일이 없습니다: $DIR"; exit 1
fi

Q="[\"']?"   # 따옴표가 있어도 없어도
for f in "${files[@]}"; do
  if ! grep -qE '^permissions:' "$f"; then
    echo "::error file=$f::최상단 permissions: 가 없습니다. 필요한 권한만 적으세요(예: contents: read)."; fail=1
  fi
  if grep -qE "^[[:space:]]*permissions:[[:space:]]*${Q}(write-all|read-all)${Q}[[:space:]]*(#.*)?$" "$f"; then
    echo "::error file=$f::permissions 를 통째(write-all·read-all)로 주었습니다. 항목별로 필요한 것만 적으세요."; fail=1
  fi
  if grep -qE '^[^#]*\bpull_request_target\b' "$f" && grep -qE "^[^#]*uses:[[:space:]]*${Q}actions/checkout@" "$f"; then
    echo "::error file=$f::pull_request_target 워크플로에서 actions/checkout 을 씁니다. PR 코드를 쓰기 권한 문맥에서 받지 않도록 pull_request 로 바꾸거나 checkout 을 빼세요."; fail=1
  fi
  secrets=$(grep -E '^[^#]*secrets\.' "$f" | grep -oE 'secrets\.[A-Za-z0-9_]+' | grep -vx 'secrets\.GITHUB_TOKEN' | sort -u | tr '\n' ' ')
  if [ -n "$secrets" ]; then
    echo "::warning file=$f::GITHUB_TOKEN 밖의 비밀값을 씁니다(이름만): ${secrets}— 필요한 작업에만 쓰는지 리뷰에서 확인하세요."
  fi
done

[ $fail -eq 0 ] && echo "Actions 권한 검사 통과 (워크플로 ${#files[@]}개, 자동 검사 가능한 형태 기준)"
exit $fail
