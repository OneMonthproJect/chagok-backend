"""JaCoCo XML 리포트를 GitHub 작업 요약(Markdown)으로 만든다 (개선 스터디 2회차 영역 3·4).
전체 줄·분기 커버리지와, 줄 커버리지가 가장 낮은 클래스 10개(15줄 이상)를 보여 준다. 실패 기준은 두지 않는다(보고만).

사용: python3 coverage-summary.py <jacoco xml> <제목>
"""
import os
import sys
import xml.etree.ElementTree as ET

path, title = sys.argv[1], sys.argv[2]
print(f"### {title}")
if not os.path.exists(path):
    print("커버리지 리포트가 없습니다 (테스트가 돌지 않았거나 빌드 실패).\n")
    sys.exit(0)

root = ET.parse(path).getroot()


def ratio(node, kind):
    for c in node.findall("counter"):
        if c.get("type") == kind:
            missed, covered = int(c.get("missed")), int(c.get("covered"))
            return covered, missed + covered
    return 0, 0


rows = []
for kind, label in (("LINE", "줄"), ("BRANCH", "분기"), ("METHOD", "메서드")):
    cov, tot = ratio(root, kind)
    rows.append(f"| {label} | {cov:,} / {tot:,} | {100 * cov / tot:.1f}% |" if tot else f"| {label} | 0 / 0 | - |")
print("| 지표 | 덮인 / 전체 | 비율 |\n|---|---|---|\n" + "\n".join(rows))

low = []
for pkg in root.findall("package"):
    for cls in pkg.findall("class"):
        cov, tot = ratio(cls, "LINE")
        if tot >= 15:
            low.append((cov / tot, tot - cov, cls.get("name").split("/chagok/")[-1]))
low.sort()
if low:
    print("\n<details><summary>줄 커버리지가 낮은 클래스 10개 (15줄 이상)</summary>\n")
    print("| 클래스 | 줄 커버리지 | 안 덮인 줄 |\n|---|---|---|")
    for r, missed, name in low[:10]:
        print(f"| `{name}` | {100 * r:.0f}% | {missed} |")
    print("\n</details>")
print()
