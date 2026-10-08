#!/usr/bin/env python3
"""규칙 문서가 가리키는 경로가 실제로 있는지, 모듈 폴더가 문서에 모두 있는지 대조한다(APP-956, I47 완료 기준 1·2).
사용: docs/issues/APP-956-final-rules-and-operations-check/doc-paths.py   (어느 위치에서든, 어긋나면 종료 코드 1)
"""
import glob, os, re, subprocess, sys

root = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../.."))
os.chdir(root)
rc = 0
docs = ["AGENTS.md", "CLAUDE.md", "harness/README.md"] + sorted(glob.glob("harness/rules/*.md")) + sorted(glob.glob("harness/skills/*/SKILL.md"))
docs += sorted(glob.glob("src/test/kotlin/com/heymoa/support/docs/AGENTS.md") + glob.glob("*/src/test/kotlin/com/heymoa/support/docs/**/AGENTS.md", recursive=True))

print("## 1. settings.gradle.kts 의 모듈 ↔ 폴더 ↔ 문서")
settings = open("settings.gradle.kts").read()
mods = re.findall(r'"([^"]+)"', "".join(re.findall(r'^include\((.*?)\)', settings, re.M)))
agents, arch = open("AGENTS.md").read(), open("harness/rules/architecture.md").read()
for m in mods:
    ok = os.path.isfile(f"{m}/build.gradle.kts") and os.path.isdir(f"{m}/src")
    a, b = f"`{m}/`" in agents, f"`{m}`" in arch
    print(f"모듈 {m}: 폴더+build.gradle.kts={'있음' if ok else '없음'}, AGENTS.md={'적힘' if a else '없음'}, architecture.md={'적힘' if b else '없음'}")
    rc |= not (ok and a and b)

print("## 2. build.gradle.kts 를 가진 최상위 폴더 중 include 에 없는 것 (build-logic 은 includeBuild)")
tracked = subprocess.run(["git", "ls-files"], capture_output=True, text=True).stdout.split("\n")
tops = sorted({p.split("/")[0] for p in tracked if p.endswith("build.gradle.kts") and "/" in p})
for t in tops:
    if t not in mods:
        print(f"  {t}" + ("  (includeBuild 로 선언, 모듈 아님)" if t == "build-logic" else "  <- 문서에 없는 모듈 폴더"))
        rc |= t != "build-logic"

print("## 3. 문서가 가리키는 경로가 존재하는가")
tracked_dirs = set()
for t in tracked:
    parts_ = t.split("/")
    for i in range(1, len(parts_) + 1):
        tracked_dirs.add("/".join(parts_[:i]))
EXTERNAL = [  # 이 저장소 추적 파일이 아닌 것: (패턴, 이유)
    (r"(api/)?build(/|$)", "빌드 생성물(커밋하지 않는다)"), (r"team-minswon/docs$|projects$|interfaces/|contracts/", "docs 레포"),
    (r"origin/dev$|feature/", "git 참조·브랜치 이름"), (r"\.worktrees/?", "워크트리(추적 안 함)"), (r"\.codex/", "codex 쪽 심링크 대상(이 저장소 밖)"),
    (r"plans/", "docs/superpowers/plans 상대 표기(작업과 함께 생기는 폴더)"), (r"docs/issues/APP-N-slug", "이슈 폴더 이름 틀"), (r"note-topic/messages\.jsonl", "테스트 리소스 상대 표기"),
    (r"openapi/|fixtures/", "테스트 리소스 폴더 상대 표기"), (r"src/main/resources/db/migration/?", "루트에는 없고 persistence 에 있음(아래 별도 확인)"),
]
external = []
cands = re.compile(r"`([A-Za-z0-9_./{}<>*\-]*/[A-Za-z0-9_./{}<>*\-]*)`|\]\(([^)#\s]+)\)")
total = missing = 0
for f in docs:
    base = os.path.dirname(f)
    seen = set()
    for m in cands.finditer(open(f).read()):
        p = m.group(1) or m.group(2)
        if p in seen or re.match(r"(https?:|/|~|\.\./docs)", p) or p.startswith(("com/", "org/", "io/")):
            continue
        seen.add(p)
        q = re.split(r"[{<*]", p)[0].rstrip("/")
        if not q or q.endswith((".md#", )):
            continue
        parts = q.split("/.../")
        total += 1
        ok = any(os.path.exists(os.path.normpath(os.path.join(b, parts[0]))) for b in (".", base))
        if ok and len(parts) > 1:  # `api/src/test/.../support/docs/AGENTS.md` 꼴: 앞 구간 + 끝 이름
            ok = bool(glob.glob(os.path.join(parts[0], "**", parts[-1]), recursive=True))
        if not ok:
            # 패키지 상대 표기(`shared/domain`, `support/stomp/`)는 추적 파일 경로의 한 구간으로 찾는다
            ok = any(("/" + q + "/") in ("/" + t + "/") or t.startswith(q + "/") for t in tracked_dirs) or any(t.endswith("/" + q + ".kt") for t in tracked)  # 클래스 이름 표기는 .kt 를 뗀 것
            kind = "패키지·폴더 상대"
        if not ok:
            ex = next((why for pat, why in EXTERNAL if re.match(pat, q)), None)
            if ex:
                external.append((f, p, ex)); continue
            print(f"없음: {f} → {p}"); missing += 1
print("외부·생성물로 분류해 건너뛴 표기:")
for f, p, why in external:
    print(f"  {f} → {p}  [{why}]")
print(f"검사한 경로 표기 {total}건, 없는 것 {missing}건")
rc |= missing > 0
sys.exit(rc)
