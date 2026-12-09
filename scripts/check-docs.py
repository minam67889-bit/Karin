#!/usr/bin/env python3
"""Documentation integrity checks: relative links resolve, required PM files exist, and every
milestone has a status from the allowed vocabulary. Runs without a JDK."""
import pathlib, re, sys

root = pathlib.Path(__file__).resolve().parent.parent
problems = []

REQUIRED = [
    "PROJECT_STATUS.md", "IMPLEMENTATION_LOG.md", "TEST_RESULTS.md",
    "KNOWN_ISSUES.md", "DECISIONS.md", "SECURITY_FINDINGS.md",
]
for name in REQUIRED:
    if not (root / name).exists():
        problems.append(f"missing required file: {name}")

STATUSES = {"NOT_STARTED", "IN_PROGRESS", "BLOCKED", "COMPLETED"}
status_doc = root / "PROJECT_STATUS.md"
if status_doc.exists():
    text = status_doc.read_text()
    for m in re.finditer(r"\|\s*\*\*M(\d)\*\*[^|]*\|[^|]*\|\s*\*?\*?([A-Z_]+)\*?\*?\s*\|", text):
        if m.group(2) not in STATUSES:
            problems.append(f"M{m.group(1)} has invalid status '{m.group(2)}'")
    if "M1" not in text:
        problems.append("PROJECT_STATUS.md has no milestone table")

link_re = re.compile(r"\[[^\]]*\]\(([^)#]+)(#[^)]*)?\)")
checked = 0
for md in list(root.glob("*.md")) + list((root / "docs").rglob("*.md")):
    for target in link_re.findall(md.read_text()):
        rel = target[0].strip()
        if not rel or rel.startswith(("http://", "https://", "mailto:")):
            continue
        checked += 1
        if not (md.parent / rel).resolve().exists():
            problems.append(f"{md.relative_to(root)} → broken link: {rel}")

print(f"documents: {len(list(root.glob('*.md'))) + len(list((root / 'docs').rglob('*.md')))}  relative links checked: {checked}")
if problems:
    print("\nPROBLEMS:")
    for p in problems:
        print("  -", p)
    sys.exit(1)
print("RESULT: PASS — all required files present, all relative links resolve, milestones valid")
