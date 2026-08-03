# harness v002 (2026-07-30)

rule **7개**, skill **2개**, hook **0개**입니다.

**왜 이렇게 됐는지는 여기 안 적습니다** — rule [`docs-layout`](rules/docs-layout.md)이 하네스
안에 설계 문서를 두는 것을 금지합니다. 하네스는 지시이고 설계는 `docs/`입니다.
v001에서 무엇이 틀려서 무엇을 바꿨는지는
[`docs/superpowers/specs/2026-07-30-app-305-harness-v002.md`](../../docs/superpowers/specs/2026-07-30-app-305-harness-v002.md)에
있습니다.

## 매 세션 읽히는 rule

`.claude/rules/`는 CLAUDE.md와 같은 우선순위로 전부 로드됩니다. 매번 컨텍스트를 먹으니 짧게
쓰고, 자세한 절차는 skill로 내립니다. **skill을 안 열어도 걸려야 하는가**가 기준입니다.

| rule | 무엇 |
|---|---|
| [`architecture`](rules/architecture.md) | 서비스는 유스케이스 하나, 진입은 `operator fun invoke`, `Service → Handler → Repo` 단방향, 조회 DAO, 엔티티 캡슐화 |
| [`api-contract`](rules/api-contract.md) | DTO는 presentation, 외부 식별자는 TSID, 계약은 코드에서 나온다, docs repo 미러 |
| [`testing`](rules/testing.md) | 스택·명명, 외부 HTTP는 `MockWebServer`만, 어떤 도구도 안 보는 경로, 커밋 전 명령 |
| [`logging`](rules/logging.md) | 로거 선언, 메시지 형식, INFO·WARN·ERROR 기준 |
| [`data-migration`](rules/data-migration.md) | 값을 덮기 전에 원본, 되돌릴 계획, V 번호, `baseline-on-migrate` |
| [`docs-layout`](rules/docs-layout.md) | 설계·계획·리뷰 기록을 어디에 쓰나, spec을 언제 쓰나 |
| [`issue-tracking`](rules/issue-tracking.md) | 이슈 생성 시 채울 것, 상태 전이, 댓글을 다는 다섯 순간, 워크트리 착수 |

## 부를 때 읽히는 skill

| skill | 언제 |
|---|---|
| [`pr-flow`](skills/pr-flow/SKILL.md) | PR을 올리고 병합할 때. 계약 미러가 같이 움직여야 하는 자리 |
| [`code-review`](skills/code-review/SKILL.md) | 리뷰할 때. codex와 리뷰 subagent가 같이 씁니다. **렌즈 표의 원본입니다** — 루트 `AGENTS.md`에 사본을 두지 않습니다 |

## hook은 두지 않습니다

**규칙은 rule에 적고, 지키는 것은 읽는 쪽에 맡깁니다.** hook은 그 세션에서만 걸리고
(codex·터미널에는 안 걸립니다) 감싸면 우회되고 오탐을 냅니다. 규칙을 읽고 지킬 수 있는
상대에게는 유지 비용만 남습니다.

강제가 정말 필요해지는 자리가 생기면 **먼저 플랫폼 기능을 봅니다** — 브랜치 보호,
`.gitignore`, 기존 도구 설정. 그것으로 안 되는 것만 하네스가 짊어집니다.

## 심링크 연결

| 종류 | 연결 |
|---|---|
| rule | `.claude/rules` → `harness/v002-2026-07-30/rules` |
| skill | `.claude/skills` → `harness/v002-2026-07-30/skills` |
| skill (codex) | `.codex/skills` → 같은 폴더 |
| skill (codex 프로젝트 자동탐색) | `.agents/skills` → 같은 폴더 |

codex 0.145.0은 레포의 `.agents/skills/`를 프로젝트 skill로 자동 탐색합니다. 세 자리가 같은
폴더를 보게 해서 사본을 하나로 만듭니다.

```bash
ln -sfn ../harness/v002-2026-07-30/rules  .claude/rules
ln -sfn ../harness/v002-2026-07-30/skills .claude/skills
ln -sfn ../harness/v002-2026-07-30/skills .codex/skills
ln -sfn ../harness/v002-2026-07-30/skills .agents/skills
```

## 다음 버전으로 올리는 시점

마일스톤마다, 그리고 **`fix:`·`revert` 커밋이 쌓였을 때**입니다. 누군가 실제로 밟은 함정이고
커밋 본문이 대개 원인을 자백합니다.

주기적으로 돌릴 필요는 없습니다 — `fix:`는 30커밋당 1건꼴이라 대부분의 크론은 빈손입니다.

오타나 문구 수정은 이 폴더 안에서 그대로 고칩니다. git이 이미 추적합니다.
