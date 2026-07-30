#!/usr/bin/env python3
"""dev·main으로의 직접 push를 막습니다.

GitHub 브랜치 보호가 더 싼 해법이지만 이 레포는 private 무료 플랜이라 못 씁니다
(`gh api repos/:owner/:repo/branches/dev/protection` → 403 "Upgrade to GitHub Pro").
CI는 push된 뒤에 돌아 이미 늦습니다. 그래서 hook이 유일한 도구입니다.

실측 근거: 2026-07-30 기준 최근 5커밋 중 3개(APP-282·APP-288·f2e117b)가 PR 없이 dev에
들어갔고, 그중 APP-288은 공개 계약 변경 + Flyway 마이그레이션이었습니다.

문자열 매칭이 아니라 토큰으로 봅니다. `git -C . push`·`git  push`·`HEAD:refs/heads/dev`가
전부 우회 경로였습니다 (codex 리뷰 P1 셋).
"""
import json
import re
import shlex
import subprocess
import sys

PROTECTED = {"dev", "main"}
# 값을 따로 받는 git 전역 옵션. 이 뒤 토큰은 하위 명령이 아닙니다.
OPTS_WITH_VALUE = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--exec-path"}


def segments(command):
    """`&&`·`||`·`;`·`|`로 나눈 각 명령을 토큰 리스트로 돌려줍니다."""
    for raw in re.split(r"&&|\|\||[;|\n]", command):
        try:
            tokens = shlex.split(raw)
        except ValueError:
            continue
        if tokens:
            yield tokens


def is_git_push(tokens):
    if not tokens or tokens[0] != "git":
        return False
    i = 1
    while i < len(tokens) and tokens[i].startswith("-"):
        if tokens[i] in OPTS_WITH_VALUE:
            i += 1
        i += 1
    return i < len(tokens) and tokens[i] == "push"


def destination_refs(tokens):
    """push 인자에서 목적지 ref 이름만 뽑습니다."""
    for arg in tokens:
        if arg.startswith("-"):
            continue
        ref = arg.lstrip("+")
        if ":" in ref:
            ref = ref.rsplit(":", 1)[1]
        yield re.sub(r"^refs/heads/", "", ref)


def main():
    try:
        command = json.load(sys.stdin).get("tool_input", {}).get("command", "")
    except Exception:
        # hook이 깨져서 모든 Bash를 막는 것이 더 나쁩니다.
        return 0
    if not command:
        return 0

    pushes = [t for t in segments(command) if is_git_push(t)]
    if not pushes:
        return 0

    blocked = set()
    try:
        branch = subprocess.run(
            ["git", "symbolic-ref", "--short", "HEAD"],
            capture_output=True, text=True, timeout=5,
        ).stdout.strip()
    except Exception:
        branch = ""
    if branch in PROTECTED:
        blocked.add(branch)
    for tokens in pushes:
        blocked |= {r for r in destination_refs(tokens) if r in PROTECTED}

    if not blocked:
        return 0

    print(
        f"{'·'.join(sorted(blocked))} 브랜치로의 직접 push를 막았습니다.\n\n"
        "이 레포는 PR로 병합합니다 (CLAUDE.md \"커밋과 PR\", skill pr-flow).\n"
        "직접 push하면 codex 리뷰 회차·PR 템플릿·사람의 눈이 전부 빠지는데,\n"
        "dev push도 CI를 돌리므로 초록불이 떠서 아무 신호가 없습니다.\n\n"
        "feature/app-N-slug 브랜치에서 PR을 올리세요.",
        file=sys.stderr,
    )
    return 2


if __name__ == "__main__":
    sys.exit(main())
