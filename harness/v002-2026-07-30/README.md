# harness v002 (2026-07-30)

rule **7개**, skill **2개**, hook **1개**입니다.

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
| [`testing`](rules/testing.md) | 스택·명명, 외부 HTTP는 `MockWebServer`만, CI가 안 보는 경로, 커밋 전 명령 |
| [`logging`](rules/logging.md) | 로거 선언, 메시지 형식, INFO·WARN·ERROR 기준 |
| [`data-migration`](rules/data-migration.md) | 값을 덮기 전에 원본, 되돌릴 계획, V 번호, `baseline-on-migrate` |
| [`docs-layout`](rules/docs-layout.md) | 설계·계획·리뷰 기록을 어디에 쓰나, spec을 언제 쓰나 |
| [`issue-tracking`](rules/issue-tracking.md) | 이슈 생성 시 채울 것, 상태 전이, 댓글을 다는 다섯 순간 |

## 부를 때 읽히는 skill

| skill | 언제 |
|---|---|
| [`pr-flow`](skills/pr-flow/SKILL.md) | PR을 올리고 병합할 때. 계약 미러가 같이 움직여야 하는 자리 |
| [`code-review`](skills/code-review/SKILL.md) | 리뷰할 때. codex와 리뷰 subagent가 같이 씁니다. **렌즈 표의 원본입니다** — 루트 `AGENTS.md`에 사본을 두지 않습니다 |

## 도구 호출을 막는 hook

| hook | 무엇 |
|---|---|
| [`block-protected-push`](hooks/block-protected-push.py) | 이 레포의 `dev`·`main` 직접 push를 막습니다. docs·heymoa-web 미러 push는 막지 않습니다 |

**실수를 막는 용도이고 우회를 막는 용도가 아닙니다.** `bash -c`·`env`·`xargs`로 감싸면
못 잡고, `python3`가 없으면 조용히 비활성화되고, Claude Code `PreToolUse`에만 걸립니다 —
codex 세션과 사람의 터미널에는 안 걸립니다. 자세한 한계는 파일 상단 docstring에 있습니다.

## 심링크 연결

| 종류 | 연결 |
|---|---|
| rule | `.claude/rules` → `harness/v002-2026-07-30/rules` |
| hook | `.claude/hooks` → `harness/v002-2026-07-30/hooks` |
| skill | `.claude/skills` → `harness/v002-2026-07-30/skills` |
| skill (codex) | `.codex/skills` → 같은 폴더 |
| skill (codex 프로젝트 자동탐색) | `.agents/skills` → 같은 폴더 |

codex 0.145.0은 레포의 `.agents/skills/`를 프로젝트 skill로 자동 탐색합니다. 세 자리가 같은
폴더를 보게 해서 사본을 하나로 만듭니다. hook 배선은 `.claude/settings.json`입니다.

```bash
ln -sfn ../harness/v002-2026-07-30/rules  .claude/rules
ln -sfn ../harness/v002-2026-07-30/hooks  .claude/hooks
ln -sfn ../harness/v002-2026-07-30/skills .claude/skills
ln -sfn ../harness/v002-2026-07-30/skills .codex/skills
ln -sfn ../harness/v002-2026-07-30/skills .agents/skills
```

## 다음 버전으로 올리는 시점

마일스톤마다, 그리고 **`fix:`·`revert` 커밋이 쌓였을 때**입니다. 누군가 실제로 밟은 함정이고
커밋 본문이 대개 원인을 자백합니다.

주기적으로 돌릴 필요는 없습니다 — `fix:`는 30커밋당 1건꼴이라 대부분의 크론은 빈손입니다.

오타나 문구 수정은 이 폴더 안에서 그대로 고칩니다. git이 이미 추적합니다.
