#!/usr/bin/env bash
# GitHub Actions 최소 권한 검사 (세 레포 공통 — 세 레포의 이 파일을 같게 유지, D-97 S3, chagok-docs#318).
# 사용: bash .github/scripts/workflow-permissions.sh [워크플로 폴더, 기본 .github/workflows]
# 막는 것:
#   1) 최상단 permissions: 가 없는 워크플로 (없으면 저장소 기본 권한을 받는다 — 기본이 read여도 설정이 바뀌면 넓어짐)
#   2) write-all / read-all 같은 통째 권한
#   3) pull_request_target 워크플로에서 actions/checkout (쓰기 권한·비밀값이 있는 문맥에서 PR 코드를 받는 위험한 조합)
# 알리는 것(경고): secrets. 사용 — GITHUB_TOKEN 밖의 비밀값을 쓰는 곳은 리뷰 때 확인한다.
# 자동으로 볼 수 있는 형태만 본다. 여기서 통과해도 권한이 최소라는 보장은 아니다(작업별 권한은 리뷰).
set -uo pipefail
DIR="${1:-.github/workflows}"
fail=0
shopt -s nullglob
files=("$DIR"/*.yml "$DIR"/*.yaml)
if [ ${#files[@]} -eq 0 ]; then
  echo "::error::워크플로 파일이 없습니다: $DIR"; exit 1
fi

for f in "${files[@]}"; do
  if ! grep -qE '^permissions:' "$f"; then
    echo "::error file=$f::최상단 permissions: 가 없습니다. 필요한 권한만 적으세요(예: contents: read)."; fail=1
  fi
  if grep -nE '^[[:space:]]*permissions:[[:space:]]*(write-all|read-all)[[:space:]]*$' "$f" >/dev/null; then
    echo "::error file=$f::permissions 를 통째(write-all·read-all)로 주었습니다. 항목별로 필요한 것만 적으세요."; fail=1
  fi
  if grep -qE '^[[:space:]]*pull_request_target:' "$f" && grep -qE 'uses:[[:space:]]*actions/checkout@' "$f"; then
    echo "::error file=$f::pull_request_target 워크플로에서 actions/checkout 을 씁니다. PR 코드를 쓰기 권한 문맥에서 받지 않도록 pull_request 로 바꾸거나 checkout 을 빼세요."; fail=1
  fi
  secrets=$(grep -oE '\$\{\{[[:space:]]*secrets\.[A-Za-z0-9_]+' "$f" | grep -v 'secrets.GITHUB_TOKEN' | sort -u | tr '\n' ' ')
  if [ -n "$secrets" ]; then
    echo "::warning file=$f::GITHUB_TOKEN 밖의 비밀값을 씁니다: $secrets— 필요한 작업에만 쓰는지 리뷰에서 확인하세요."
  fi
done

[ $fail -eq 0 ] && echo "Actions 권한 검사 통과 (워크플로 ${#files[@]}개, 자동 검사 가능한 형태 기준)"
exit $fail
