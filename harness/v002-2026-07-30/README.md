# harness v002 (2026-07-30)

rule **7개**, skill **2개**, hook **1개**입니다.

v001(2026-07-26)을 실측으로 감사해 고친 것입니다. 설계와 근거는
[`docs/superpowers/specs/2026-07-30-app-305-harness-v002.md`](../../docs/superpowers/specs/2026-07-30-app-305-harness-v002.md)에
있습니다.

## v001에서 무엇이 틀렸나

v001 README는 **"낡은 사실의 승격이 이 작업의 가장 큰 위험"**이라고 스스로 적었습니다.
나흘 뒤 그 위험이 실현됐습니다 — 여섯 곳이 어긋나 있었고, 그중 하나는 **따라 하면 Gradle이
교착에 빠져 만족시킬 수 없는 명령**이었습니다.

| 무엇 | 어떻게 |
|---|---|
| `docs/AGENTS.md`가 `test spotlessCheck clean openapi3` | `clean`이 `test` 뒤라 exit=1. `CLAUDE.md`는 같은 절차를 반대로 적고 있었습니다 |
| `asyncapi/AGENTS.md`의 오디오 상한 1 MiB | 계약은 48,000 byte. 21배 |
| 중첩 `AGENTS.md` 둘이 루트 `AGENTS.md`를 "규칙의 원본"으로 지목 | 루트는 재편 때 코드 리뷰 전용으로 성격이 바뀌었습니다 |
| 소스 주석 3곳이 `AGENTS.md ④`·`⑤`를 참조 | 그 번호 목록이 없어졌습니다 |
| `CLAUDE.md` 디렉터리 트리가 한 단계 얕음 | `presentation/` 직하에 Controller가 하나도 없습니다 |
| README의 실측 수치 | `*IT` 48로 적었는데 마지막 수정 시점에 이미 49였습니다 |

**마지막 것이 구조적입니다.** rule `docs-layout`이 "코드가 원본인 값을 문서에 옮기지 않습니다"를
금지하는데 v001 README가 그걸 어겼습니다. 그래서 v002는 **수치를 적지 않고 세는 명령만
남깁니다** (아래 "대조하는 법").

## 매 세션 읽히는 rule

`.claude/rules/`는 CLAUDE.md와 같은 우선순위로 전부 로드됩니다. 매번 컨텍스트를 먹으니 짧게
쓰고, 자세한 절차는 skill로 내립니다. **skill을 안 열어도 걸려야 하는가**가 기준입니다.

| rule | 무엇 | v002 |
|---|---|---|
| [`architecture`](rules/architecture.md) | 서비스는 유스케이스 하나, `Service → Handler → Repo` 단방향, 조회 DAO, 엔티티 캡슐화 | `operator fun invoke` 규약 추가 |
| [`api-contract`](rules/api-contract.md) | DTO는 presentation, 외부 식별자는 TSID, 계약은 코드에서 나온다, docs repo 미러 | — |
| [`testing`](rules/testing.md) | 스택·명명·우선순위·커밋 전 명령 | 단위 접미어, JUnit 허용 범위, **MockWebServer만**, CI 사각지대 추가 |
| [`docs-layout`](rules/docs-layout.md) | 설계·계획·리뷰 기록을 어디에 쓰나 | **spec을 언제 쓰나** 추가 |
| [`issue-tracking`](rules/issue-tracking.md) | Linear 상태 전이와 댓글을 다는 다섯 순간 | **생성 시 필드·제목 형식·sub-issue 기준**, Backlog/Todo 기준 추가 |
| [`data-migration`](rules/data-migration.md) | 값을 덮기 전에 원본, 되돌릴 계획, V 번호 | **신설** |
| [`logging`](rules/logging.md) | 로거 선언, 메시지 형식, INFO·WARN·ERROR 기준 | **신설** |

## 부를 때 읽히는 skill

| skill | 언제 | v002 |
|---|---|---|
| [`pr-flow`](skills/pr-flow/SKILL.md) | PR을 올리고 병합할 때 | 미러 push 순서·권한, PR 템플릿 변경 반영 |
| [`code-review`](skills/code-review/SKILL.md) | 리뷰할 때. codex와 리뷰 subagent가 같이 씁니다 | 렌즈 **출처 분리**, `harness/` 리뷰 절 분리 |

렌즈 표에 **출처 칸**이 생겼습니다. 리뷰 기록 두 건(`app-166`·`app-218`)이 실제로 뒷받침하는
`소스 위생`·`계약과 미러` 둘만 "실측"이고 나머지는 rule에서 온 것입니다. v001은 "기록이
한 건뿐"이라 적었는데 그 시점에 이미 두 건이었습니다.

## hook을 하나 만들었습니다

v001은 hook 0개였고, 근거는 **"server의 금지는 대부분 코드 구조라 경로로 판정할 수 없다"**
였습니다. 그 판단은 지금도 대체로 맞습니다. 다만 **한 가지가 코드 구조가 아니라 git ref**라
예외였습니다.

[`hooks/block-protected-push.py`](hooks/block-protected-push.py) — `dev`·`main`으로의 직접
push를 막습니다.

**왜 hook만이 답인가.** 더 싼 해법 둘을 먼저 봤습니다.

| 후보 | 왜 안 되나 |
|---|---|
| GitHub 브랜치 보호 | private 무료 플랜이라 **403**. `gh api repos/:owner/:repo/branches/dev/protection` |
| CI | push된 **뒤에** 돕니다. 이미 늦습니다 |

실측 근거가 있습니다 — 2026-07-30 기준 최근 5커밋 중 **3개가 PR 없이 dev에 들어갔고**,
그중 APP-288은 공개 계약 변경 + Flyway 마이그레이션이었습니다. `dev` push도 CI를 돌리므로
초록불이 떠서 아무 신호가 없었습니다.

**한계를 알고 씁니다.** 실수를 막는 용도이고 우회를 막는 용도가 아닙니다.

| 안 잡는 것 | |
|---|---|
| `bash -c '...'`·`env git push`·`xargs git push` | 쫓아가면 과합니다 |
| `python3`가 PATH에 없을 때 | exec가 실패하고 Claude Code는 그것을 차단으로 안 봅니다. **조용히 비활성화됩니다** |
| codex 세션·사람의 터미널 | Claude Code `PreToolUse`에만 걸립니다 |

**docs·heymoa-web 미러 push는 안 막습니다.** `pr-flow` §2가 그 push를 필수 절차로 지정하고
그 레포들도 기본 브랜치가 `dev`입니다. hook이 `git rev-parse --show-toplevel`로 이 레포인지
확인하고, 아니면 통과시킵니다. 안 그러면 v002가 지키려던 것(미러 누락 — codex가 APP-218에서
P1으로 잡은 자리)을 v002가 방해합니다.

**내용 검사 hook도, 그것을 대신할 테스트도 만들지 않았습니다.** `Projections.constructor`·
`@DisplayName`·영문 테스트명은 **현재 위반이 0건**입니다. 발생하지 않는 것을 막는 장치는
유지 비용과 오탐만 남깁니다. rule에 적혀 있으면 됩니다.

실제 위반이 있는 것(한글 없는 테스트명·엔티티 setter·`MockRestServiceServer`)은 **고치는 것으로
끝냅니다** — APP-307. 고치면 0건이 되고, 재발이 잦을 이유가 없습니다.

## ArchUnit은 여전히 안 넣습니다

codex 리뷰어 둘이 도입을 권했지만 뒤집지 않았습니다. **다만 근거를 바꿨습니다** — v001은
"유지 비용이 크다"였는데, 실제 이유는 그 규칙이 사는 것이 적기 때문입니다.

- 그 규칙의 실체가 "이름이 `Service`로 끝나는 클래스끼리의 의존"이라 **아키텍처가 아니라 명명 규약**을 검사합니다
- 나중에 `Facade` 같은 이름을 도입하면 **조용히 매칭을 멈춰** "검사되고 있다"는 착각만 남습니다
- Guava·ASM 전이 의존을 규칙 하나 값으로 사지 않습니다
- `architecture`가 `UseCase` 인터페이스를 금지해, ArchUnit이 추가로 사는 것(인터페이스 뒤에 숨은 Service)이 이 레포엔 없습니다

**대체 검사도 안 만듭니다.** 소스 텍스트를 훑는 테스트를 세우는 안이 있었지만(APP-307) 걷어
냈습니다. 위반이 0건인 것을 막는 장치는 ArchUnit이든 손으로 짠 grep이든 같은 문제를 갖습니다 —
유지 비용과 오탐입니다.

**그래서 `Service → Service`는 리뷰가 유일한 감지기로 남습니다.** rule `architecture`가 그렇게
적고 있는 것이 지금도 맞습니다.

codex 반박은 절반 맞았습니다 — "위반 0건"은 *현재 결함률*이지 *리뷰 탐지율*이 아닙니다. 그런데
그 반박이 든 근거(최근 3커밋에서 리뷰가 아예 안 돌았음)의 원인은 ArchUnit의 부재가 아니라
**PR 우회**였습니다. 거기에 대한 답이 위의 hook입니다. **리뷰가 안 도는 문제는 리뷰가 돌게
해서 풀고, 검사를 하나 더 세워서 풀지 않습니다.**

## 대조하는 법 — 수치를 안 적습니다

v001은 여기에 실측 수치를 박아뒀고 그중 하나가 나흘 만에 낡았습니다. v002는 **무엇이 0이어야
하는지와 세는 명령만** 남깁니다. 결과값은 적지 않습니다.

**"알려진 예외" 칸이 있습니다.** 지금 이 표를 돌리면 두 행이 빨간불인데, 그것이 회귀인지
아직 안 치운 부채인지 구분할 방법이 없으면 감사가 헛돕니다. 이슈가 닫히면 칸을 비웁니다 —
rule 본문에 적으면 정리된 뒤 낡습니다.

| 무엇이 참이어야 하나 | 어떻게 세나 | 알려진 예외 |
|---|---|---|
| `Projections.constructor` 0건 | `grep -rn "Projections.constructor" src --include="*.kt"` | — |
| `@DisplayName` 0건 | `grep -rn "@DisplayName" src --include="*.kt"` | — |
| `*IntegrationTest` 접미어 0건 | `find src/test -name "*IntegrationTest.kt" -not -name "Abstract*"` — 기반 클래스는 제외합니다 | — |
| `Service → Service` 직접 주입 0건 | `*Service.kt`의 생성자 파라미터에 `*Service` 타입이 있는지 | — |
| Kotest 이름에 한글이 있다 | `grep -rnE '(^\|[[:space:]])(describe\|context\|it)\("[^가-힣"]*"\)' src/test --include="*.kt"` — **앞의 공백을 요구해야 합니다.** 안 그러면 `spl`**`it`**`(";")` 같은 것이 걸립니다 | **3건 (APP-307)** |
| 엔티티 `var`에 `protected set` | `@Entity` 파일의 생성자 `var` 다음 줄 | **7건 (APP-307)** |
| Service 진입 메서드가 `operator fun invoke` | `grep -rL "operator fun invoke" $(find src/main -name "*Service.kt")` | **`Relay*Service` 둘** — rule `architecture`가 인정한 SSE 예외입니다 |
| logger가 전부 `getLogger(javaClass)` | `grep -rn "LoggerFactory.getLogger(" src/main --include="*.kt" \| grep -v javaClass` | — |
| 외부 호출 클라이언트에 로거가 있다 | `analysis`·`agentchat`·`integration`의 `infra` 클라이언트 | **4건 (APP-311)** |
| `MockRestServiceServer` 실사용 0건 | `grep -rn "MockRestServiceServer" src/test --include="*.kt" \| grep -vE ':[0-9]+: *(\*\|//)'` — **주석을 걸러야 합니다.** `HeymoaAiApiIT`가 "이걸 쓰면 안 되는 이유"를 주석으로 남기고 있고 그건 지우면 안 됩니다. `grep -rn`이 `경로:줄번호:`를 앞에 붙이므로 `^\s*\*`로는 안 걸립니다 | **`OAuthTokenClientTest` 1건 (APP-307)** |
| 하네스 링크 깨짐 0건 | 상대 링크를 따라가 존재 확인 | — |
| asyncapi 계약 유효 | `npx --yes @asyncapi/cli validate asyncapi.yml` | — |
| 계약 생성이 도는가 | `./gradlew clean openapi3` | — |

**이 표를 테스트로 자동화하지 않았습니다.** 대부분이 위반 0건이고, 0건인 것을 막는 검사는
유지 비용과 오탐만 남깁니다 — 실제로 이 표의 명령을 짜다가 세 번 틀렸습니다(`split(";")` 안의
`it("...")`를 잡음, `grep -rn`의 `경로:줄번호:` 접두어 때문에 주석 제외 실패,
`AbstractIntegrationTest`를 위반으로 셈). 규칙이 rule에 적혀 있으면 됩니다.

이 표는 **감사할 때 사람이나 에이전트가 돌리는 것**입니다. 예외 칸의 이슈가 닫히면 칸을
비웁니다.

## 중첩 `AGENTS.md` 둘의 상호참조를 고쳤습니다

v001은 "건드리지 않았습니다"라고 의도적 무조치를 선언했는데, 그 결과 두 파일이 **성격이 바뀐
루트 `AGENTS.md`**를 계속 "규칙의 원본"으로 가리켰습니다. 루트는 이제 코드 리뷰만 담습니다.

`CLAUDE.md`와 `.claude/rules/`를 가리키도록 고쳤습니다. 파일 자체는 그 자리에 그대로 둡니다 —
이미 그 디렉터리에서 일할 때 읽히고, rule로 올리면 얇은 래퍼가 되어 같은 사실이 두 곳에
생깁니다.

## 심링크 연결

| 종류 | 연결 |
|---|---|
| rule | `.claude/rules` → `harness/v002-2026-07-30/rules` |
| hook | `.claude/hooks` → `harness/v002-2026-07-30/hooks` |
| skill | `.claude/skills` → `harness/v002-2026-07-30/skills` |
| skill (codex) | `.codex/skills` → 같은 폴더 |
| skill (codex 프로젝트 자동탐색) | `.agents/skills` → 같은 폴더 |

codex 0.145.0은 레포의 `.agents/skills/`를 프로젝트 skill로 자동 탐색합니다. 세 자리가 같은
폴더를 보게 해서 사본을 하나로 만듭니다.

```bash
ln -sfn ../harness/v002-2026-07-30/rules  .claude/rules
ln -sfn ../harness/v002-2026-07-30/hooks  .claude/hooks
ln -sfn ../harness/v002-2026-07-30/skills .claude/skills
ln -sfn ../harness/v002-2026-07-30/skills .codex/skills
ln -sfn ../harness/v002-2026-07-30/skills .agents/skills
```

## 다음 버전으로 올리는 시점

마일스톤마다, 그리고 **`fix:`·`revert` 커밋이 쌓였을 때**입니다. 이번 감사에서 확정한 P1
다섯 중 셋이 `fix:` 커밋 diff에서 나왔습니다 — 누군가 실제로 밟은 함정이고 커밋 본문이 대개
원인을 자백합니다.

주기적으로 돌릴 필요는 없습니다. 실측상 `fix:`는 약 30커밋당 1건이라 대부분의 크론은
빈손입니다. 사건 없이 낡는 것(수치·경로)은 하네스가 아니라 테스트가 잡아야 합니다.

`code-review` 렌즈를 실측으로 갈아끼우는 것은 같은 유형이 **3회 이상** 반복될 때입니다.
