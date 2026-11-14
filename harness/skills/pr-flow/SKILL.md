---
name: pr-flow
description: Use when opening or landing a PR in heymoa-server — covers batching several issues into one PR, the branch/commit format, the PR body template, the local gate, the docs-repo contract mirror, and production safety (prod DB, deploy)
metadata:
  short-description: PR을 올리고 병합하는 절차
---

# PR을 올리고 병합하는 절차

heymoa-web과 달리 **이 레포는 PR로 병합합니다.** CI는 PR과 `dev`·`main` push에서
`spotlessCheck`를 돌고, 테스트는 `CI_TESTS=true`일 때만 돕니다(평소엔 `bootJar`, 정본은 `.github/workflows/ci.yml`). 그래서 로컬에서 먼저 돌리세요.
CI는 그물이지 게이트가 아닙니다.

## 브랜치와 커밋

- 기본 브랜치는 `dev`입니다. 작업은 `feature/app-{Linear번호}-{설명}`에서 합니다.
- 커밋 제목은 **conventional prefix + 한글 요약**입니다 (`feat: 회의 종료 서비스와 분석 잡 생성 추가`, `fix:`, `test:`, `style:`, `docs:`).
- **PR 제목은 `[APP-{번호}] 제목`입니다.** conventional prefix는 커밋에만 붙이고 PR 제목에는 붙이지 않습니다. 두 형식이 다른 것이 자주 틀리는 자리입니다.
- **`dev`에 남는 이름은 PR 제목입니다.** 브랜치의 커밋 제목이 아닙니다 — squash가 어느 쪽을 가져가는지는 §5.
- **직접 push하지 않습니다.** `dev`·프로젝트 브랜치에는 PR 병합으로만 들어갑니다.

## 여러 이슈는 한 브랜치·PR 하나로 모읍니다

이슈마다 PR을 쪼개지 않습니다. push·PR마다 CI가 돌고 GitHub Actions 한도가 얼마 남지 않았습니다
(2026-10-21). 함께 나갈 이슈들을 한 브랜치에 쌓아 PR 하나로 올립니다.

- 브랜치는 먼저 잡은 이슈 번호로 땁니다(`feature/app-{첫 번호}-{설명}`).
- **커밋은 이슈마다 나누고** 본문에 그 이슈 번호를 적습니다(`APP-1303`). PR 하나가 이슈 여럿을 닫아도 커밋으로 되짚을 수 있게.
- PR 제목은 `[APP-1303·1304·1306] 제목`, squash 제목은 `[APP-1303·1304·1306] 제목 (#N)`. Related Issue에 전부 링크합니다.
- push는 묶음이 끝난 뒤 한 번입니다. 그 전에 §1 게이트를 로컬에서 끝냅니다 — CI를 확인 도구로 쓰지 않습니다.
- PRO 프로젝트 브랜치(`pro-N/슬러그`)가 있으면 PR의 base를 그 브랜치로 하고, 프로젝트가 끝나면 pro → `dev` PR을 **rebase merge**(`gh pr merge --rebase`)합니다. APP 커밋이 `dev`에 하나씩 보여야 해서 squash하지 않습니다.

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

ktlint가 `build`를 게이트합니다.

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
| STOMP 메시지·목적지(전사·노트 토픽) | 루트 `asyncapi.yml` | docs `asyncapi-web-server-stomp.yml`(**바이트 복사**) → **heymoa-web `asyncapi-stomp.yml`**(바이트 복사) |

⚠️ **`clean` 없이 `openapi3`만 돌리면 계약이 오염됩니다.** `restdocs-api-spec`은
`build/generated-snippets/`에 남아 있는 스니펫을 전부 긁어모읍니다. 엔드포인트를 지운 뒤
`clean` 없이 재생성하면 **삭제된 경로가 계약에 되살아납니다.** 미러에 복사하기 전에 경로
수를 세어 보는 것이 마지막 방어선입니다.

`clean openapi3` 뒤 `git -C "$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")/../docs" show origin/main:contracts/specs/openapi3-server.yml | diff - build/api-spec/openapi3.yml`(워크트리 안에서도 docs 저장소를 찾습니다)
로 미러와 같은지 봅니다(`../docs` 는 docs repo 체크아웃 자리). **계약을 바꿨으면 다른 게 정상, 안 바꿨으면 같아야 합니다.**
안 바꿨는데 다르면 미러가 이미 낡았거나 `clean` 을 빠뜨린 것입니다. asyncapi 도 같은 꼴로 `… show origin/main:contracts/specs/asyncapi-web-server-stomp.yml | diff - asyncapi.yml` 입니다(APP-1620 에서 합본을 갈라 바이트 사본이 됐습니다).
WebSocket 계약 내용을 바꿨으면 `info.version` 을 올립니다(APP-1546 은 안 올려 미러가 낡은 것이 4일 숨었습니다).

**REST는 docs에서 끝나지 않습니다.** 사슬은 `server 코드 → 생성 → docs → web 사본 → web 생성
클라이언트`이고, docs까지만 옮기면 web이 낡은 훅으로 남습니다. web 사본은
`openapi3-server.yml`에서 **`/internal/**`(경로 수는 docs `contracts/README.md` §1 표)를 제거한 것**이라 그대로 복사하면 안 됩니다 —
브라우저가 부르지 않는 훅과 목이 생깁니다. 손으로 지우지 않고 web 레포의 `node scripts/sync-openapi.mjs <docs origin/main 의 openapi3-server.yml>`
로 만듭니다(입력은 워킹 트리가 아니라 `git show origin/main:` 으로 읽은 것). 그 뒤 `pnpm orval`까지 돌려야 끝입니다.
**기준은 경로 접두사 `/internal` 하나입니다** — web 이 부르지 않는 운영자 전용 public 경로(`/v1/admin/**`·`/v1/billing/operator/**`)도
사본에 그대로 둡니다.

⚠️ docs `asyncapi-web-server.yml`(채팅·사용자 이벤트 SSE)은 **docs가 원본**이라 server 가 덮어쓰지 않습니다.
server 가 복사하는 곳은 `asyncapi-web-server-stomp.yml` 하나입니다.

계약을 바꿨으면 관련 repo PR과 Linear에 그 commit SHA를 남깁니다. **PR 템플릿의 Impact에
`계약 미러` 칸이 있습니다** — SHA를 못 적으면 안 옮긴 것입니다.

**순서는 미러가 먼저입니다.** docs 미러 PR 병합(사용자 확인 뒤) → server 병합. 반대로 하면 배포 창 동안 web이
낡은 계약으로 코드를 생성합니다. 그래서 docs 미러는 squash 전 feature 브랜치의 생성물로 만들고, 상태 줄에는 dev SHA 대신
「server dev, APP-N 병합분」처럼 적습니다.

**docs repo `main` 에 직접 push하지 않습니다.** 그 레포의 `AGENTS.md`가 "커밋·push는 사용자가 요청할
때만"으로 못박고 있습니다. docs 브랜치에 로컬 커밋까지 하고, 브랜치 push 와 PR 은 사용자 확인 뒤에 합니다.

## 3. PR 본문은 템플릿을 채웁니다

`.github/pull_request_template.md` 구조(Related Issue / Summary / Verification / Impact /
Checklist / Notes)를 따릅니다.

- **Related Issue** — Linear 이슈 링크. 부모·선행 관계가 있으면 같이 적습니다.
- **Summary** — 1~5 bullet. 흐름·의존·상태 전이가 있으면 mermaid 한 장.
- **Verification** — **실제로 돌린 것만** 체크합니다. 안 돌리고 체크하면 게이트가 거짓말이 됩니다. 계약을 건드렸으면 조건부 두 줄도 채웁니다 — REST는 `clean openapi3`(경로 수 기재), WebSocket은 asyncapi 검증.
- **Impact** — API / DB·마이그레이션 / 설정·배포 / 모니터링 / **계약 미러**. 해당 없으면 `없음`.
- **Notes** — **확인한 사실과 추정을 구분합니다.** 리뷰어가 판단할 설계 선택과 알려진 갭을 적습니다.

## 4. 리뷰 — 사용자가 요청할 때만

codex 리뷰는 기본으로 돌리지 않습니다. 오래 걸리고, §1 게이트로 충분하다는 것이 사용자
판단입니다(2026-10-18). 요청받았을 때는 `codex exec review --base dev`를 돌립니다. 무엇을 어떤
라벨로 적는지는 skill [`code-review`](../code-review/SKILL.md)가 정합니다. P1·P2를 고치고 다시
돌립니다. 회차 기록은 PR 코멘트에 남습니다 — 레포에 리뷰 기록 파일을 만들지 않습니다.

병합되면 Linear 이슈를 Done으로 옮기고 완료 댓글을 답니다
(rule [`issue-tracking`](../../rules/issue-tracking.md) ⑤).

## 5. 병합합니다

squash로 병합하고 **제목을 직접 넘깁니다.**

```bash
gh pr merge <번호> --squash --subject "[APP-{번호}] {PR 제목} (#<번호>)"
# 여러 이슈: --subject "[APP-1303·1304·1306] {PR 제목} (#<번호>)"
```

`--subject` 없이 병합하면 GitHub이 **PR의 커밋 수에 따라 다른 것**을 가져갑니다.

| PR의 커밋 | 기본 제목 |
|---|---|
| 둘 이상 | PR 제목 + `(#N)` |
| **하나** | **그 커밋 메시지** — `fix: ...`가 그대로 `dev`에 남습니다 |

그래서 커밋 하나짜리 PR만 이력에서 형식이 어긋납니다. #211·#213·#215·#216 넷이 이렇게
들어갔고 나중에 되썼습니다.

### 이미 들어간 제목을 고칠 때

**워킹 트리를 안 건드리는 방법**을 씁니다. 다른 세션이 같은 트리에서 일하고 있을 수 있고,
`git rebase`는 깨끗한 트리를 요구해서 못 씁니다.

```bash
git branch backup/<태그> <브랜치>                          # 되돌릴 자리
NEW=$(git commit-tree <old>^{tree} -p <parent>)           # 작성자·날짜는 GIT_AUTHOR_* 로 넘깁니다
git update-ref refs/heads/<브랜치> $NEW <old>
git diff <old> $NEW                                       # 비어 있어야 합니다
git push --force-with-lease=<브랜치>:<old> origin <브랜치>
```

`commit-tree`는 인덱스도 워킹 트리도 안 봅니다 — 트리가 그대로라 다른 세션의 미커밋 변경이
살아 있습니다.

**`dev`로의 force push는 배포를 건드리지 않습니다.** `deploy.yml`은 `workflow_dispatch`
전용이라 push로는 안 돕니다. CI만 다시 돕니다.

## 운영은 건드리지 않습니다

병합과 배포는 다른 일입니다. 사용자가 실제로 쓰는 환경이라 되돌릴 수 없는 일이 생깁니다.

- **배포(`deploy.yml` 수동 실행)는 사용자가 명시적으로 지시할 때만** 합니다. 병합했다고, 급해 보인다고 돌리지 않습니다.
- **운영 DB는 매번 사용자 허락을 받은 뒤 읽기 전용으로만** 조회합니다(읽기 전용 세션, 개수·상태 위주). 한 번 받은 허락을 다음 조회에 이어 쓰지 않습니다. `INSERT`·`UPDATE`·`DELETE`·DDL은 하지 않습니다.
- **운영에서 시험하지 않습니다.** 부하·연속 요청·시험 워크스페이스 생성은 lab에서 합니다. 운영은 배포 뒤 로그·지표 관측만입니다(2026-10-02, 운영에 버스트 시험을 돌렸다가 중단당했습니다).
- 운영에 닿으려고 lab을 거쳤으면 끝나고 **터널(SSM 포워딩)과 임시 파일을 정리합니다.** lab 인스턴스 자체의 켜고 끄기는 사용자 몫입니다.

## 자주 틀리는 것

- 커밋은 `feat:`, PR 제목은 `[APP-N]`. 섞어 쓰는 일이 잦습니다.
- `gh pr merge --squash`를 `--subject` 없이 돌리기. 커밋이 하나면 `dev` 이력에 `fix:`가 남습니다.
- build 산출물(`build/api-spec/openapi3.yml`)을 커밋하기. `.gitignore`가 막지만 경로를 우회하면 들어갑니다.
- 계약만 바꾸고 미러를 안 옮기기. web이 조용히 낡습니다.
- Verification을 안 돌리고 체크하기.
- 이슈마다 PR을 하나씩 올리기. 묶어서 하나로 올립니다.
- 병합 뒤 묻지 않고 배포하기.
