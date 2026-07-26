# harness v001 (2026-07-26)

heymoa-server의 첫 하네스입니다. rule 5개, skill 2개, **hook 0개**입니다.

`AGENTS.md` 114줄 한 파일을 성격에 따라 나누고 `CLAUDE.md`를 신설했습니다. **새 규칙을
지어낸 것이 아닙니다** — 이 레포가 이미 가진 내용을 재배치했습니다. 형식은 heymoa-web
[APP-200]이 확정한 것을 그대로 따랐고, 설계는 web 레포의
`docs/superpowers/specs/2026-07-26-app-200-agent-harness-restructure-design.md`에 있습니다
(사본을 여기 두지 않습니다).

## 매 세션 읽히는 rule

`.claude/rules/`는 CLAUDE.md와 같은 우선순위로 전부 로드됩니다. 매번 컨텍스트를 먹으니 짧게
쓰고, 자세한 절차는 skill로 내립니다. **skill을 안 열어도 걸려야 하는가**가 기준입니다.

| rule | 무엇 |
|---|---|
| [`architecture`](rules/architecture.md) | 서비스는 유스케이스 하나, `Service → Handler → Repo` 단방향, 조회 DAO, 엔티티 캡슐화 |
| [`api-contract`](rules/api-contract.md) | DTO는 presentation, 외부 식별자는 TSID, 계약은 코드에서 나온다, docs repo 미러 |
| [`testing`](rules/testing.md) | 스택·명명(`IT`·`E2eTest`)·우선순위·커밋 전 명령 |
| [`docs-layout`](rules/docs-layout.md) | 설계·계획·리뷰 기록을 어디에 쓰나 |
| [`issue-tracking`](rules/issue-tracking.md) | Linear 상태 전이와 댓글을 다는 다섯 순간 |

## 부를 때 읽히는 skill

| skill | 언제 | 상태 |
|---|---|---|
| [`pr-flow`](skills/pr-flow/SKILL.md) | PR을 올리고 병합할 때. 계약 미러가 같이 움직여야 하는 자리 | 기존 절차를 옮긴 것 |
| [`code-review`](skills/code-review/SKILL.md) | 리뷰할 때. codex와 리뷰 subagent가 같이 씁니다 | 신규 |

`code-review`의 렌즈는 **실측으로 뽑은 것이 아닙니다.** 이 레포는 리뷰 기록이 한 건뿐이라
(`docs/codex-review-app-166.md`) 통계로 말할 수 없어서, 지어내는 대신 rule이 존재하는 이유를
렌즈로 썼습니다. 기록이 쌓이면 갈아끼웁니다. 그 사실을 skill 안에도 적어뒀습니다.

## hook을 만들지 않았습니다

web은 hook 1개가 있고 server는 0개입니다. **두 레포의 hook 수가 다른 것이 정상이며, 대칭을
만들려고 없는 hook을 지어내지 않습니다.**

server의 금지는 대부분 코드 구조라 경로로 판정할 수 없습니다.

| 금지 | 맞는 도구 | 지금 |
|---|---|---|
| `Service → Service` 직접 호출 | ArchUnit / Konsist | 리뷰가 봅니다 |
| `Projections.constructor` 사용, `@DisplayName` 사용 | ktlint 커스텀 룰 | 리뷰가 봅니다 |
| build 산출물 커밋 | `.gitignore` | 이미 막고 있습니다 |

내용 grep hook으로 흉내내면 약한 강제와 오탐을 둘 다 얻습니다. **ArchUnit/Konsist는 도입하지
않기로 했습니다** — 현재 규모에서 얻는 것보다 유지 비용이 큽니다. 레이어 규칙은 리뷰가
유일한 감지기로 남습니다.

## 중첩 `AGENTS.md` 둘을 건드리지 않았습니다

`src/test/kotlin/com/heymoa/support/docs/AGENTS.md`와 그 아래 `asyncapi/AGENTS.md`는 이미 그
디렉토리에서 일할 때 읽히는 자리에 있습니다. 별도 skill로 올리면 "저것을 읽어라"만 하는 얇은
래퍼가 되어 같은 사실이 두 곳에 생깁니다. rule `api-contract`에 링크 한 줄만 뒀습니다.

(`bin/` 아래 사본은 gitignore된 빌드 산출물이고 내용도 같습니다. 조치하지 않았습니다.)

## 옮기면서 확인한 것

**낡은 사실의 승격이 이 작업의 가장 큰 위험입니다.** 산문일 때는 참고 문서지만 rule이 되는
순간 매 세션 로드되는 권위를 갖습니다. web에서는 여덟 건이 어긋나 있었습니다.

### 고친 것

| # | `AGENTS.md`가 말하던 것 | 실제 | 조치 |
|---|---|---|---|
| 1 | 미러를 `contracts/openapi3-server.yml`·`contracts/asyncapi-web-server.yml`로 복사 | docs repo가 2026-07-26에 재편돼 루트 `contracts/`가 `origin/main`에 없습니다 (`develop/MVP1/contracts/`로 이동) | 깊은 경로를 박지 않고 `INDEX.md`를 진입점으로, 원본·미러 판정의 정본으로 `develop/MVP1/interfaces/api-registry.md`를 가리킵니다 |
| 2 | asyncapi 검증 명령이 규칙에만 있음 | gradle 태스크도 CI 스텝도 없습니다 — 순수 수동입니다 | 명령이 실제로 도는 것을 확인하고(0 errors), **CI에 없다**는 사실을 CLAUDE.md와 `pr-flow`에 명시했습니다 |

### 대조해서 맞았던 것

규칙이 말하는 것이 코드와 일치했습니다. 어긋난 것이 없어 그대로 옮겼습니다.

- `Projections.constructor` 사용 **0건**, `@DisplayName` 사용 **0건**
- 테스트 명명 실태: `*IT` 48 · `*E2eTest` 9 · `*DocsTest` 19. `*IntegrationTest` 접미어 위반 0건 (`AbstractIntegrationTest`는 기반 클래스 자신)
- `AbstractIntegrationTest` · `AbstractE2eTest` · `ExposedEnumContractTest` 셋 다 실재
- `Handler` 31개 · `Dao` 26개 실재, `@Tsid` 18곳 사용
- `.github/pull_request_template.md`가 실재하고 규칙이 말하는 6개 섹션 구조 그대로
- `.github/workflows/ci.yml`이 PR과 `main`·`dev` push에서 `spotlessCheck` + `build`를 돌림
- gradle `openapi3` 태스크 실재

## 심링크 연결

| 종류 | 연결 |
|---|---|
| rule | `.claude/rules` → `harness/v001-2026-07-26/rules` |
| skill | `.claude/skills` → `harness/v001-2026-07-26/skills` |
| skill (codex) | `.codex/skills` → 같은 폴더 |
| skill (codex 프로젝트 자동탐색) | `.agents/skills` → 같은 폴더 |

**심링크가 넷인 이유.** codex 0.145.0은 레포의 `.agents/skills/`를 프로젝트 skill로 자동
탐색합니다 — web 작업(APP-200)에서 실측했습니다. 세 자리가 같은 폴더를 보게 해서 사본을
하나로 만듭니다.

```bash
ln -sfn ../harness/v001-2026-07-26/rules  .claude/rules
ln -sfn ../harness/v001-2026-07-26/skills .claude/skills
ln -sfn ../harness/v001-2026-07-26/skills .codex/skills
ln -sfn ../harness/v001-2026-07-26/skills .agents/skills
```

git이 심링크를 mode `120000`으로 추적합니다.

## 다음 버전으로 올리는 시점

마일스톤마다 올립니다. 오타나 문구 수정은 이 폴더 안에서 그대로 고칩니다 — git이 이미
추적합니다. 다음 후보는 리뷰 기록이 쌓여 `code-review`의 렌즈를 실측으로 갈아끼울 때입니다.
