#!/usr/bin/env python3
"""백엔드 의존성 취약점 검사 (D-97 S3, chagok-docs#318). 표준 라이브러리만 쓴다.

사용: python3 .github/scripts/osv-audit.py <gradle-dependencies 출력 파일> [무시 목록 파일]
  - 입력: ./gradlew dependencies --configuration runtimeClasspath 출력(직접·전이 의존성, 실제 해석된 버전)
  - 조회: OSV(https://osv.dev, 무료·키 불필요) — GitHub Advisory DB(GHSA)를 포함한다
  - 실패(exit 1): 심각도 HIGH·CRITICAL이 하나라도 있으면, 또는 OSV 조회에 실패하면(검사를 못 한 것을 통과로 보지 않음)
  - 경고만: MODERATE·LOW·심각도 없음
  - 무시 목록: 한 줄에 「ID # 사유·기한」. 위험을 받아들인 것만 적고 PR에서 리뷰받는다(목록에 있으면 실패 대신 경고)
출력: 마크다운 요약(GITHUB_STEP_SUMMARY로 넘김)과 ::error·::warning 줄.
"""
import json
import re
import sys
import time
import urllib.error
import urllib.request

OSV = "https://api.osv.dev/v1"
BLOCKING = {"CRITICAL", "HIGH"}
LINE = re.compile(r"^[|\s]*[+\\]--- (?P<dep>.+?)(?: \((?:\*|c|n)\))?$")


def parse_dependencies(text):
    """gradle dependencies 트리에서 (group:artifact, 해석된 버전) 집합을 만든다. 프로젝트·해석 실패(n)는 뺀다."""
    found = set()
    for raw in text.splitlines():
        if raw.rstrip().endswith("(n)"):
            continue
        m = LINE.match(raw.rstrip())
        if not m:
            continue
        dep = m.group("dep").strip()
        if dep.startswith("project "):
            continue
        requested, _, resolved = dep.partition(" -> ")
        parts = requested.split(":")
        if len(parts) < 2:
            continue
        name = parts[0] + ":" + parts[1]
        version = resolved.strip() if resolved else (parts[2] if len(parts) > 2 else "")
        if version and not version.startswith("{"):
            found.add((name, version))
    return sorted(found)


def call(url, body=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return json.load(response)
        except (urllib.error.URLError, TimeoutError) as e:
            if attempt == 2:
                raise
            time.sleep(2 * (attempt + 1))
    return None


def severity_of(vuln):
    severity = (vuln.get("database_specific") or {}).get("severity")
    return severity.upper() if isinstance(severity, str) else "UNKNOWN"


def load_ignored(path):
    if not path:
        return {}
    ignored = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            text = line.strip()
            if not text or text.startswith("#"):
                continue
            vuln_id, _, reason = text.partition("#")
            ignored[vuln_id.strip()] = reason.strip()
    return ignored


def main():
    if len(sys.argv) < 2:
        print("사용: osv-audit.py <gradle-dependencies 출력> [무시 목록]", file=sys.stderr)
        return 2
    with open(sys.argv[1], encoding="utf-8") as f:
        deps = parse_dependencies(f.read())
    ignored = load_ignored(sys.argv[2] if len(sys.argv) > 2 else None)
    if not deps:
        print("::error::의존성을 하나도 읽지 못했습니다. gradle dependencies 출력을 확인하세요.")
        return 1

    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in deps]
    try:
        results = []
        for start in range(0, len(queries), 500):
            results += call(OSV + "/querybatch", {"queries": queries[start:start + 500]}).get("results", [])
        hits = {}
        for (name, version), result in zip(deps, results):
            for v in result.get("vulns", []) or []:
                hits.setdefault(v["id"], set()).add(f"{name}:{version}")
        details = {vid: call(OSV + "/vulns/" + vid) for vid in sorted(hits)}
    except Exception as e:  # 조회 실패는 통과로 보지 않는다
        print(f"::error::OSV 조회 실패({type(e).__name__}). 검사를 하지 못했습니다 — 작업을 다시 실행하세요.")
        return 1

    rows, blocking = [], 0
    for vid, vuln in details.items():
        if vuln.get("withdrawn"):
            continue
        severity = severity_of(vuln)
        packages = ", ".join(sorted(hits[vid]))
        summary = (vuln.get("summary") or "").replace("|", "/")[:100]
        if vid in ignored:
            state = f"무시(목록: {ignored[vid]})"
            print(f"::warning::{vid} {severity} {packages} — 무시 목록: {ignored[vid]}")
        elif severity in BLOCKING:
            state = "차단"
            blocking += 1
            print(f"::error::{vid} {severity} {packages} — {summary}")
        else:
            state = "경고"
            print(f"::warning::{vid} {severity} {packages} — {summary}")
        rows.append(f"| {vid} | {severity} | {packages} | {state} | {summary} |")

    print(f"### 백엔드 의존성 취약점 (runtimeClasspath {len(deps)}개, OSV)\n")
    if rows:
        print("| ID | 심각도 | 의존성 | 처리 | 요약 |\n|---|---|---|---|---|")
        print("\n".join(rows))
    else:
        print("알려진 취약점 없음.")
    print(f"\n차단(HIGH·CRITICAL) {blocking}건")
    return 1 if blocking else 0


if __name__ == "__main__":
    sys.exit(main())
