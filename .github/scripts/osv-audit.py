#!/usr/bin/env python3
"""백엔드 의존성 취약점 검사 (D-97 S3, chagok-docs#318). 표준 라이브러리만 쓴다.

사용: python3 .github/scripts/osv-audit.py <gradle-dependencies 출력 파일> [무시 목록 파일]
  - 입력: ./gradlew dependencies --configuration runtimeClasspath 출력(직접·전이 의존성, 실제 해석된 버전)
  - 조회: OSV(https://osv.dev, 무료·키 불필요) — GitHub Advisory DB(GHSA)를 포함한다
  - 실패(exit 1): 심각도 HIGH·CRITICAL이 하나라도 있으면.
    검사를 못 한 것도 통과로 보지 않는다 — OSV 조회 실패, 조회 결과 개수 불일치, 해석하지 못한 의존성(FAILED·버전 없음)
  - 경고만: MODERATE·LOW, 심각도 없음(UNKNOWN — 차단하지 않고 경고로 통과하므로 리뷰 때 확인)
  - 무시 목록: 한 줄에 「ID # 사유·재검토 기한(YYYY-MM-DD)」. 위험을 받아들인 것만 적고 PR에서 리뷰받는다(목록에 있으면 실패 대신 경고).
    GHSA·CVE 별칭 어느 쪽으로 적어도 맞춘다. 기한이 없거나 지난 줄이 있으면 실패(한국 시간 기준, 기한 당일까지 유효).
    사유에 날짜가 여럿이면 마지막 날짜를 기한으로 본다. 기한 상한은 두지 않는다(정책 — 리뷰에서 본다)
출력: ::error·::warning 줄은 표준 출력, 요약 표는 GITHUB_STEP_SUMMARY(있으면)와 표준 출력.
"""
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

OSV = "https://api.osv.dev/v1"
BLOCKING = {"CRITICAL", "HIGH"}
DEADLINE = re.compile(r"\d{4}-\d{2}-\d{2}")
KST = datetime.timezone(datetime.timedelta(hours=9))
LINE = re.compile(r"^[|\s]*[+\\]--- (?P<dep>.+?)(?: \((?:\*|c|n)\))?$")
STRICTLY = re.compile(r"^\{(?:strictly|require|prefer) ([^};]+)")


def parse_dependencies(text):
    """gradle dependencies 트리에서 (group:artifact, 해석된 버전) 집합과 해석하지 못한 줄 목록을 만든다.
    프로젝트와 선언만 있고 해석 대상이 아닌 (n)은 뺀다."""
    found, problems = set(), []
    for raw in text.splitlines():
        line = raw.rstrip()
        if line.endswith("(n)"):
            continue
        m = LINE.match(line)
        if not m:
            continue
        dep = m.group("dep").strip()
        if dep.startswith("project "):
            continue
        requested, _, resolved = dep.partition(" -> ")
        parts = requested.split(":")
        if len(parts) < 2:
            problems.append(dep)
            continue
        name = parts[0] + ":" + parts[1]
        version = resolved.strip() if resolved else ":".join(parts[2:])
        strict = STRICTLY.match(version)
        if strict:
            version = strict.group(1).strip()
        if not version or " " in version or version.startswith("{"):
            problems.append(dep)
            continue
        found.add((name, version))
    return sorted(found), problems


def call(url, body=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, headers={"Content-Type": "application/json"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                return json.load(response)
        except (urllib.error.URLError, TimeoutError):
            if attempt == 2:
                raise
            time.sleep(2 * (attempt + 1))
    return None


def severity_of(vuln):
    severity = (vuln.get("database_specific") or {}).get("severity")
    return severity.upper() if isinstance(severity, str) else "UNKNOWN"


def load_ignored(path, today):
    """무시 목록을 읽는다. 줄마다 재검토 기한(YYYY-MM-DD, 그날까지 유효)이 있어야 한다.
    기한이 없거나 읽을 수 없거나 지났으면 그 줄을 문제로 돌려준다(검사 실패 — 받아들인 위험을 기한 없이 두지 않음)."""
    ignored, problems = {}, []
    if not path or not os.path.exists(path):
        return ignored, problems
    with open(path, encoding="utf-8-sig") as f:  # Windows 편집기가 붙인 BOM은 떼고 읽는다
        for number, line in enumerate(f, 1):
            text = line.strip()
            if not text or text.startswith("#"):
                continue
            vuln_id, _, reason = text.partition("#")
            dates = DEADLINE.findall(reason)
            try:
                deadline = datetime.date.fromisoformat(dates[-1]) if dates else None
            except ValueError:
                deadline = None
            if deadline is None:
                problems.append(f"{number}행 {vuln_id.strip()}: 재검토 기한(YYYY-MM-DD)이 없거나 날짜가 아닙니다")
            elif deadline < today:
                problems.append(f"{number}행 {vuln_id.strip()}: 재검토 기한 {deadline}이 지났습니다 — 업그레이드하거나 사유·기한을 다시 리뷰받으세요")
            else:
                ignored[vuln_id.strip()] = reason.strip()
    return ignored, problems


def write_summary(lines):
    text = "\n".join(lines)
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write(text + "\n")
    print(text)


def main():
    if len(sys.argv) < 2:
        print("사용: osv-audit.py <gradle-dependencies 출력> [무시 목록]", file=sys.stderr)
        return 2
    with open(sys.argv[1], encoding="utf-8") as f:
        deps, problems = parse_dependencies(f.read())
    ignored, ignore_problems = load_ignored(sys.argv[2] if len(sys.argv) > 2 else None, datetime.datetime.now(KST).date())
    if ignore_problems:
        for problem in ignore_problems:
            print(f"::error::무시 목록 {problem}")
        return 1
    if problems:
        for dep in problems:
            print(f"::error::해석하지 못한 의존성: {dep} — gradle dependencies 출력을 확인하세요(검사를 못 한 것을 통과로 보지 않음).")
        return 1
    if not deps:
        print("::error::의존성을 하나도 읽지 못했습니다. gradle dependencies 출력을 확인하세요.")
        return 1

    queries = [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in deps]
    try:
        results = []
        for start in range(0, len(queries), 500):
            results += call(OSV + "/querybatch", {"queries": queries[start:start + 500]}).get("results", [])
        if len(results) != len(queries):
            raise ValueError(f"OSV 결과 {len(results)}개, 질의 {len(queries)}개")
        hits = {}
        for (name, version), result in zip(deps, results):
            for v in result.get("vulns", []) or []:
                hits.setdefault(v["id"], set()).add(f"{name}:{version}")
        details = {vid: call(OSV + "/vulns/" + vid) for vid in sorted(hits)}
    except Exception as e:  # 조회 실패는 통과로 보지 않는다
        print(f"::error::OSV 조회 실패({type(e).__name__}: {e}). 검사를 하지 못했습니다 — 작업을 다시 실행하세요.")
        return 1

    rows, blocking = [], 0
    for vid, vuln in details.items():
        if vuln.get("withdrawn"):
            continue
        severity = severity_of(vuln)
        packages = ", ".join(sorted(hits[vid]))
        summary = (vuln.get("summary") or "").replace("|", "/")[:100]
        matched = next((i for i in [vid, *(vuln.get("aliases") or [])] if i in ignored), None)
        if matched:
            state = f"무시(목록 {matched}: {ignored[matched]})"
            print(f"::warning::{vid} {severity} {packages} — 무시 목록({matched}): {ignored[matched]}")
        elif severity in BLOCKING:
            state = "차단"
            blocking += 1
            print(f"::error::{vid} {severity} {packages} — {summary}")
        elif severity == "UNKNOWN":
            state = "경고(심각도 없음 — 리뷰 때 확인)"
            print(f"::warning::{vid} 심각도 없음(리뷰 때 확인) {packages} — {summary}")
        else:
            state = "경고"
            print(f"::warning::{vid} {severity} {packages} — {summary}")
        rows.append(f"| {vid} | {severity} | {packages} | {state} | {summary} |")

    lines = [f"### 백엔드 의존성 취약점 (runtimeClasspath {len(deps)}개, OSV)", ""]
    if rows:
        lines += ["| ID | 심각도 | 의존성 | 처리 | 요약 |", "|---|---|---|---|---|", *rows]
    else:
        lines.append("알려진 취약점 없음.")
    lines += ["", f"차단(HIGH·CRITICAL) {blocking}건"]
    write_summary(lines)
    return 1 if blocking else 0


if __name__ == "__main__":
    sys.exit(main())
