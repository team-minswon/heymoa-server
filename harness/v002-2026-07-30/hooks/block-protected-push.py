#!/usr/bin/env python3
"""이 레포(heymoa-server)의 dev·main으로의 직접 push를 막습니다.

GitHub 브랜치 보호가 더 싼 해법이지만 이 레포는 private 무료 플랜이라 못 씁니다
(`gh api repos/:owner/:repo/branches/dev/protection` → 403 "Upgrade to GitHub Pro").
CI는 push된 뒤에 돌아 이미 늦습니다. 그래서 hook이 유일한 도구입니다.

실측 근거: 2026-07-30 기준 최근 5커밋 중 3개(APP-282·APP-288·f2e117b)가 PR 없이 dev에
들어갔고, 그중 APP-288은 공개 계약 변경 + Flyway 마이그레이션이었습니다.

**이 레포만 봅니다.** skill `pr-flow`가 계약 미러를 docs·heymoa-web에 push하라고 지시하고
그 레포들도 기본 브랜치가 `dev`입니다. 남의 레포 push를 막으면 v002가 지키려던 것(미러 누락,
codex가 APP-218에서 P1으로 잡은 자리)을 v002가 방해합니다.

**목적지가 명시되지 않았을 때만 현재 브랜치를 봅니다.** `dev`에 서서 새 feature 브랜치를
미는 것(`git push -u origin feature/x`)은 정상입니다.

## 알려진 한계

- `bash -c '...'`·`env git push`·`xargs git push`는 못 잡습니다. **실수를 막는 용도이고
  우회를 막는 용도가 아닙니다.**
- `python3`가 PATH에 없으면 exec가 실패하고 Claude Code는 그것을 차단으로 보지 않습니다 —
  조용히 비활성화됩니다.
- Claude Code의 `PreToolUse`에만 걸립니다. codex 세션과 사람의 터미널에는 안 걸립니다.
"""
import json
import os
import re
import shlex
import subprocess
import sys

PROTECTED = {"dev", "main"}
# 값을 따로 받는 git 전역 옵션. 이 뒤 토큰은 하위 명령이 아닙니다.
OPTS_WITH_VALUE = {"-C", "-c", "--git-dir", "--work-tree", "--namespace", "--exec-path"}


def strip_heredocs(command):
    """heredoc 본문을 지웁니다. 문서에 적은 예시 명령을 실제 명령으로 오인하지 않게."""
    return re.sub(r"<<-?\s*(['\"]?)(\w+)\1.*?^\2$", "<<HEREDOC", command, flags=re.S | re.M)


def segments(command):
    """`&&`·`||`·`;`·`|`·서브셸 괄호로 나눈 각 명령을 토큰 리스트로 돌려줍니다."""
    for raw in re.split(r"&&|\|\||[;|()\n]", strip_heredocs(command)):
        try:
            tokens = shlex.split(raw)
        except ValueError:
            continue  # 인용이 안 닫힌 조각. 판정할 수 없어 넘깁니다
        if tokens:
            yield tokens


def git_push_args(tokens):
    """git push 세그먼트면 (-C 값, push 뒤 인자들)을, 아니면 None을 돌려줍니다."""
    if not tokens or tokens[0] != "git":
        return None
    directory, i = None, 1
    while i < len(tokens) and tokens[i].startswith("-"):
        if tokens[i] in OPTS_WITH_VALUE:
            if tokens[i] == "-C" and i + 1 < len(tokens):
                directory = tokens[i + 1]
            i += 1
        i += 1
    if i >= len(tokens) or tokens[i] != "push":
        return None
    return directory, [a for a in tokens[i + 1:] if not a.startswith("-")]


def destination_refs(args):
    """push 인자에서 목적지 ref 이름만 뽑습니다. 첫 인자는 remote입니다."""
    for arg in args[1:]:
        ref = arg.lstrip("+")
        if ":" in ref:
            ref = ref.rsplit(":", 1)[1]
        yield re.sub(r"^refs/heads/", "", ref)


def git_out(directory, *args):
    try:
        return subprocess.run(
            ["git", "-C", directory, *args], capture_output=True, text=True, timeout=5
        ).stdout.strip()
    except Exception:
        return ""


def main():
    try:
        command = json.load(sys.stdin).get("tool_input", {}).get("command", "")
    except Exception:
        return 0  # hook이 깨져서 모든 Bash를 막는 것이 더 나쁩니다
    if not command:
        return 0

    this_repo = git_out(os.getcwd(), "rev-parse", "--show-toplevel")
    if not this_repo:
        return 0

    cwd = os.getcwd()
    blocked = set()
    for tokens in segments(command):
        # 같은 명령줄 안의 `cd`를 따라갑니다 — `cd ../docs && git push`는 남의 레포입니다.
        if tokens[0] == "cd" and len(tokens) > 1:
            cwd = tokens[1] if os.path.isabs(tokens[1]) else os.path.join(cwd, tokens[1])
            continue
        parsed = git_push_args(tokens)
        if parsed is None:
            continue
        directory, args = parsed
        target = directory if directory else cwd
        if not os.path.isabs(target):
            target = os.path.join(cwd, target)
        if git_out(target, "rev-parse", "--show-toplevel") != this_repo:
            continue  # 남의 레포. pr-flow가 요구하는 미러 push가 여기 걸립니다

        refs = list(destination_refs(args))
        if refs:
            blocked |= {r for r in refs if r in PROTECTED}
        elif git_out(target, "symbolic-ref", "--short", "HEAD") in PROTECTED:
            # 목적지가 없으면 현재 브랜치가 나갑니다.
            blocked.add(git_out(target, "symbolic-ref", "--short", "HEAD"))

    if not blocked:
        return 0

    print(
        f"{'·'.join(sorted(blocked))} 브랜치로의 직접 push를 막았습니다 (heymoa-server).\n\n"
        ' 이 레포는 PR로 병합합니다 (CLAUDE.md "커밋과 PR", skill pr-flow).\n'
        "직접 push하면 codex 리뷰 회차·PR 템플릿·사람의 눈이 전부 빠지는데,\n"
        "dev push도 CI를 돌리므로 초록불이 떠서 아무 신호가 없습니다.\n\n"
        "feature/app-N-slug 브랜치에서 PR을 올리세요.\n"
        "docs·heymoa-web 미러 push는 막지 않습니다.",
        file=sys.stderr,
    )
    return 2


if __name__ == "__main__":
    sys.exit(main())
