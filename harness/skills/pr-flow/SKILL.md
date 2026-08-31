---
name: pr-flow
description: Use when opening or landing a PR in heymoa-server — covers the branch/commit format, the PR body template, the local gate (CI is paused), and the docs-repo contract mirror that must move in the same flow
metadata:
  short-description: PR을 올리고 병합하는 절차
---

# PR을 올리고 병합하는 절차

heymoa-web과 달리 **이 레포는 PR로 병합합니다.** CI는 잠정 중단이라(2026-08-01, Actions 비용)
게이트가 로컬뿐입니다 — 안 돌리고 올리면 빨간불조차 안 뜨고 그대로 병합됩니다.

## 브랜치와 커밋

- 기본 브랜치는 `dev`입니다. 작업은 `feature/app-{Linear번호}-{설명}`에서 합니다.
- 커밋 제목은 **conventional prefix + 한글 요약**입니다 (`feat: 회의 종료 서비스와 분석 잡 생성 추가`, `fix:`, `test:`, `style:`, `docs:`).
- **PR 제목은 `[APP-{번호}] 제목`입니다.** conventional prefix는 커밋에만 붙이고 PR 제목에는 붙이지 않습니다. 두 형식이 다른 것이 자주 틀리는 자리입니다.

## 0. 워크트리를 팝니다

메인 트리를 브랜치로 끌고 다니지 않습니다. `./gradlew spotlessCheck build`가 한 번에 1~2분
걸리고, 그동안 급한 확인이 들어오면 stash와 checkout이 섞입니다. 워크트리는 디렉토리가
따로라 메인 트리의 `dev`를 그대로 둔 채 나란히 볼 수 있습니다.

```bash
cd <레포 루트>                       # 워크트리 안이 아니라 메인 트리에서 시작합니다
git switch dev && git pull --ff-only
git worktree add .worktrees/app-N -b feature/app-N-slug dev
```

`git fetch`만 하고 넘어가지 않습니다. fetch는 `origin/dev`만 옮기고 메인 트리에 체크아웃된
로컬 `dev`는 그대로라, 뒤에서 브랜치를 비교할 때 낡은 기준을 보게 됩니다.

`.worktrees/`는 `.gitignore`에 있습니다. Gradle 캐시는 사용자 홈에 있어 공유되므로 따로
준비할 것이 없습니다.

계약을 건드렸으면 `./gradlew clean openapi3` 산출물이 그 워크트리의 `build/`에 생깁니다.
미러에 복사할 때 어느 트리에서 만든 것인지 확인하세요.

PR은 워크트리에서 push하고, 병합 뒤 정리는 메인 트리에서 합니다. 워크트리 안에서
`git switch dev`는 실패합니다 — `dev`를 이미 메인 트리가 잡고 있어 git이 같은 브랜치의
이중 체크아웃을 거부합니다. 머지가 끝나면 `git worktree remove .worktrees/app-N`으로 지웁니다.

## 1. 검증을 통과시킵니다

```bash
./gradlew spotlessCheck build
```

ktlint가 `build`를 게이트합니다. **CI가 멈춰 있어 이것이 유일한 게이트입니다.**

WebSocket 계약을 건드렸으면 함께 돌립니다.

```bash
npx --yes @asyncapi/cli validate asyncapi.yml
```

CI에는 없는 수동 명령입니다. 안 돌리면 아무도 안 잡아줍니다.

## 2. 계약이 바뀌었으면 미러를 같은 흐름에 넣습니다

REST 시그니처·DTO나 WebSocket 메시지를 건드렸으면 docs repo(`team-minswon/docs`) 미러가
같이 움직여야 합니다. 안 하면 web이 낡은 계약으로 코드를 생성합니다.

**깊은 경로를 외우지 말고 확인하고 움직입니다.** 원본·미러·복사 방향의 정본은 docs repo
`main`의 `contracts/README.md`입니다(docs는 2026-08-11에 `INDEX.md`를 폐기했습니다 — 그 레포
`AGENTS.md` §1). 계약 폴더는 두 번 옮겨졌습니다. 또 옮겨질 수 있으니 더 깊은 경로를 여기 박지 않습니다.

| 바꾼 것 | 원본 | 어디로 |
|---|---|---|
| REST 시그니처·DTO | server 코드 | **`./gradlew clean openapi3`** 산출물 → docs `openapi3-server.yml` → **heymoa-web `openapi3.yml`** → **`pnpm orval`** |
| 전사 STOMP 메시지·목적지 | 루트 `asyncapi.yml` | docs `asyncapi-web-server.yml`의 **전사 구간에만** |

⚠️ **`clean` 없이 `openapi3`만 돌리면 계약이 오염됩니다.** `restdocs-api-spec`은
`build/generated-snippets/`에 남아 있는 스니펫을 전부 긁어모읍니다. 엔드포인트를 지운 뒤
`clean` 없이 재생성하면 **삭제된 경로가 계약에 되살아납니다.** 미러에 복사하기 전에 경로
수를 세어 보는 것이 마지막 방어선입니다.

**REST는 docs에서 끝나지 않습니다.** 사슬은 `server 코드 → 생성 → docs → web 사본 → web 생성
클라이언트`이고, docs까지만 옮기면 web이 낡은 훅으로 남습니다. web 사본은
`openapi3-server.yml`에서 **`/internal/**` 3경로를 제거한 것**이라 그대로 복사하면 안 됩니다 —
브라우저가 부르지 않는 훅과 목이 생깁니다. web 레포에서 `pnpm orval`까지 돌려야 끝입니다.

⚠️ `asyncapi-web-server.yml`은 **합본**입니다. agent 채팅 SSE 구간은 **docs가 원본**이라
덮어쓰지 않습니다. 어느 구간을 만지는지 먼저 확인하세요.

계약을 바꿨으면 관련 repo PR과 Linear에 그 commit SHA를 남깁니다. **PR 템플릿의 Impact에
`계약 미러` 칸이 있습니다** — SHA를 못 적으면 안 옮긴 것입니다.

**순서는 미러가 먼저입니다.** docs 미러 push → server 병합. 반대로 하면 배포 창 동안 web이
낡은 계약으로 코드를 생성합니다.

**docs repo에 직접 push하지 않습니다.** 그 레포의 `AGENTS.md`가 "커밋·push는 사용자가 요청할
때만"으로 못박고 있습니다. 로컬 커밋까지 하고 push는 사용자 확인 뒤에 합니다.

## 3. PR 본문은 템플릿을 채웁니다

`.github/pull_request_template.md` 구조(Related Issue / Summary / Verification / Impact /
Checklist / Notes)를 따릅니다.

- **Related Issue** — Linear 이슈 링크. 부모·선행 관계가 있으면 같이 적습니다.
- **Summary** — 1~5 bullet. 흐름·의존·상태 전이가 있으면 mermaid 한 장.
- **Verification** — **실제로 돌린 것만** 체크합니다. 안 돌리고 체크하면 게이트가 거짓말이 됩니다. 계약을 건드렸으면 조건부 두 줄도 채웁니다 — REST는 `clean openapi3`(경로 수 기재), WebSocket은 asyncapi 검증.
- **Impact** — API / DB·마이그레이션 / 설정·배포 / 모니터링 / **계약 미러**. 해당 없으면 `없음`.
- **Notes** — **확인한 사실과 추정을 구분합니다.** 리뷰어가 판단할 설계 선택과 알려진 갭을 적습니다.

## 4. 리뷰

병합 전 `codex exec review --base dev`를 돌립니다. 무엇을 어떤 라벨로 적는지는 skill
[`code-review`](../code-review/SKILL.md)가 정합니다. P1·P2를 고치고 다시 돌립니다.
회차 기록은 PR 코멘트에 남습니다 — 레포에 리뷰 기록 파일을 만들지 않습니다.

병합되면 Linear 이슈를 Done으로 옮기고 완료 댓글을 답니다
(rule [`issue-tracking`](../../rules/issue-tracking.md) ⑤).

## 자주 틀리는 것

- 커밋은 `feat:`, PR 제목은 `[APP-N]`. 섞어 쓰는 일이 잦습니다.
- build 산출물(`build/api-spec/openapi3.yml`)을 커밋하기. `.gitignore`가 막지만 경로를 우회하면 들어갑니다.
- 계약만 바꾸고 미러를 안 옮기기. web이 조용히 낡습니다.
- Verification을 안 돌리고 체크하기.
