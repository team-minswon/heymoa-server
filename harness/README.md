# harness

에이전트가 이 레포에서 일할 때 읽는 것들입니다. 왜 이렇게 나눴는지는 여기 안 적습니다.
rule [`docs-layout`](rules/docs-layout.md)이 하네스 안에 설계 문서를 두는 것을 금지합니다.

## 매 세션 읽히는 rule

`.claude/rules/`는 CLAUDE.md와 같은 우선순위로 전부 로드됩니다. 매번 컨텍스트를 먹으니 짧게
쓰고, 절차는 skill로 내립니다. 기준은 **skill을 안 열어도 걸려야 하는가**입니다.

| rule | 무엇 |
|---|---|
| [`modules`](rules/modules.md) | 새 코드를 어느 모듈·폴더에 둘지, 모듈 의존 방향, 의존성 선언 위치, 모듈별 빌드 |
| [`architecture`](rules/architecture.md) | 서비스는 유스케이스 하나, 진입은 `operator fun invoke`, `Service → Handler → Repo` 단방향, 조회 DAO, 엔티티 캡슐화 |
| [`exception-handling`](rules/exception-handling.md) | 의도한 실패는 `BaseException`, `require`·`check`의 자리, `AppErrorType`을 묶고 가르는 기준, `details` |
| [`logging`](rules/logging.md) | 로거 선언, 메시지 형식, INFO·WARN·ERROR 기준 |
| [`api-contract`](rules/api-contract.md) | DTO는 presentation, 외부 식별자는 TSID, 계약은 코드에서 나온다, docs repo 미러 |
| [`data-migration`](rules/data-migration.md) | 값을 덮기 전에 원본, 되돌릴 계획, 시각 번호와 out-of-order, `baseline-on-migrate` |
| [`testing`](rules/testing.md) | 스택·명명, 외부 HTTP는 `MockWebServer`만, 어떤 도구도 안 보는 경로, 커밋 전 명령 |
| [`docs-layout`](rules/docs-layout.md) | plan을 어디에 어떤 이름으로 쓰나, spec은 왜 여기 없나 |
| [`issue-tracking`](rules/issue-tracking.md) | 이슈 생성 시 채울 것, 상태 전이, 댓글을 다는 다섯 순간 |

## 부를 때 읽히는 skill

| skill | 언제 |
|---|---|
| [`pr-flow`](skills/pr-flow/SKILL.md) | 워크트리를 파고, 여러 이슈를 PR 하나로 올리고, 병합할 때. 계약 미러가 같이 움직여야 하는 자리, 운영 DB·배포를 건드리지 않는 선 |
| [`code-review`](skills/code-review/SKILL.md) | 리뷰할 때. codex와 리뷰 subagent가 같이 씁니다. 리뷰 방법의 원본이고 루트 `AGENTS.md`는 여기로 보내기만 합니다 |

## hook은 두지 않습니다

규칙은 rule에 적고, 지키는 것은 읽는 쪽에 맡깁니다. hook은 그 세션에서만 걸리고(codex와
터미널에는 안 걸립니다), 감싸면 우회되고, 오탐을 냅니다. 규칙을 읽고 지킬 수 있는 상대에게는
유지 비용만 남습니다.

강제가 정말 필요해지면 먼저 플랫폼 기능을 봅니다. 브랜치 보호, `.gitignore`, 기존 도구 설정
같은 것들입니다. 그것으로 안 되는 것만 하네스가 짊어집니다.

## 심링크

codex는 레포의 `.agents/skills/`를 프로젝트 skill로 자동 탐색합니다. 세 자리가 같은 폴더를
보게 해서 사본을 하나로 둡니다. `.codex/skills/`도 같은 것을 탐색하지만 `.agents/` 하나면
충분해서 두지 않습니다.

```bash
ln -sfn ../harness/rules  .claude/rules
ln -sfn ../harness/skills .claude/skills
ln -sfn ../harness/skills .agents/skills
```

## 고칠 때

여기서 바로 고칩니다. 버전 폴더를 새로 파지 않습니다 — 지난 상태는 git이 갖고 있고,
디렉터리로 또 얼리면 사본이 늘어나 낡은 쪽을 가리키는 링크가 생깁니다.

고칠 때가 언제인가는 `fix:`나 `revert` 커밋이 답합니다. 누군가 실제로 밟은 함정이고 커밋
본문이 대개 원인을 자백합니다. 주기적으로 훑을 필요는 없습니다 — `fix:`는 30커밋당 1건꼴이라
대부분의 크론은 빈손입니다.
