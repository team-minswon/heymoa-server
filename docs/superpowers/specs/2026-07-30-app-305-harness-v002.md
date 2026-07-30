# APP-305 하네스 v002 설계

2026-07-30

## 왜 하나

이 레포는 거의 전적으로 에이전트가 코드를 씁니다. 그래서 하네스가 곱하기입니다 — 틀린
사실 한 줄이 매 세션 로드되어 다음 에이전트를 계속 틀리게 만듭니다.

v001(2026-07-26)은 `AGENTS.md` 114줄을 재배치한 것이었고, 그때 "낡은 사실의 승격이 이 작업의
가장 큰 위험"이라고 스스로 적었습니다. 나흘 뒤 실측해 보니 **그 위험이 실현됐습니다.**

## 무엇을 실측했나

리뷰어 4개를 렌즈를 갈라 붙였습니다 — 하네스 사실 검증 / 빠진 가드레일 / 도구 스택 갭 /
하네스 결정 반박. Opus 5 둘, gpt-5.6-sol 둘입니다.

**리뷰어 결과를 그대로 받지 않았습니다.** 모든 발견을 직접 재검증했고, 그 과정에서 둘을
기각하거나 등급을 내렸습니다(시크릿 P2 → P3, 죽은 코드 대량 발견 → 오탐).

먼저 코드 쪽부터 훑었습니다. 결론은 **손댈 자리가 거의 없다**입니다.

| 의심 | 실측 | 판정 |
|---|---|---|
| 버려진 코드 | 진짜 죽은 심볼 1개 (`GetWorkspaceMemberService`) | 없음 |
| 버려진 주석 | `TODO`/`FIXME`/`HACK` 0건 | 없음 |
| 반복 코드 | DocsTest는 이미 헬퍼 추출됨. 966줄 = 21테스트 × 35줄 | 없음 |
| 확장성 | 766줄 `TranscriptionStreamHandler`는 재연결·락·generation 상태 기계 | 손댈 자리 아님 |
| 과한 테스트 | LINE 93.7% | 과하지 않음 |
| 빠진 테스트 | BRANCH 78.7%, 미커버 342개 중 63%가 17개 클래스 | 별도 이슈 |

레버리지는 전부 하네스·도구 쪽에 있었습니다.

## 확정된 결함

### P1

**1. `docs/AGENTS.md:135`의 명령이 Gradle을 교착시킵니다.**

체크리스트가 `./gradlew test spotlessCheck clean openapi3`을 지시하면서 괄호에
"`clean` 필수 — 없으면 삭제된 경로가 되살아난다"라고 적습니다. `clean`이 `test` **뒤**라
자기가 막겠다는 사고를 자기가 만듭니다. 같은 절차를 `CLAUDE.md`·`api-contract`·`pr-flow`는
`clean openapi3`(clean이 앞)으로 적어 **한 절차가 두 문서에서 반대**입니다.

같은 출발점(`./gradlew clean` 직후)에서 둘을 실제로 돌렸습니다.

| 명령 | 결과 |
|---|---|
| `test spotlessCheck clean openapi3` | **exit=1, 산출물 없음.** `Unable to make progress running work. There are items queued for execution but none of them can be started` |
| `clean openapi3` | exit=0, 223,686B, 36 paths |

태스크 그래프만 보면 "빈 계약이 나온다"로 예측되지만 실제로는 교착입니다. 조용히 틀리는
것보단 낫지만, **그 체크리스트 항목은 만족시키는 것이 불가능**하고 에이전트는 원인을 알 수
없는 Gradle 에러를 받습니다.

**2. `asyncapi/AGENTS.md:19`의 오디오 상한이 21배 틀렸습니다.**

문서는 "최대 1 MiB"라고 하고 `asyncapi.yml:284`는 `maxLength: 48000`입니다.
`TranscriptionWebSocketDocsTest:84`도 48,002 byte를 실패로 고정합니다. 1 MiB는 STOMP 전송
계층 상한이지 애플리케이션 오디오 상한이 아닙니다. 이 문서를 믿고 계약을 쓰면 런타임이
`INVALID_AUDIO_FRAME`으로 세션을 끊습니다.

**3. Flyway 지시가 0줄이고, 이미 되돌릴 수 없는 손실이 났습니다.**

`rules/`·`skills/`·`CLAUDE.md`·`AGENTS.md` 전체에서 마이그레이션 관련 실질 지시가
**0건**입니다(grep 2건은 비유와 PR 항목명). 마이그레이션 17개가 전부 에이전트 작품입니다.

`V16`이 원본을 덮었습니다.

```sql
UPDATE notes SET meeting_status = 'IN_PROGRESS' WHERE meeting_status = 'PAUSED';
```

이틀 뒤 `V17`이 복원을 시도하지만 식이 휴리스틱입니다.

```sql
WHEN EXISTS (열린 세션) THEN 'IN_PROGRESS'
WHEN meeting_started_by_user_id IS NULL THEN 'NOT_STARTED'
ELSE 'PAUSED'
```

V16 이전에 **진짜로 `IN_PROGRESS`였고 지금 열린 세션이 없는** 노트는 전부 `PAUSED`로 잘못
복원됩니다. 구분할 정보가 남아 있지 않습니다.

부수 위험 둘도 지시가 없습니다 — `baseline-on-migrate: true`(history 없는 DB에 붙으면 이전
마이그레이션을 전부 건너뛰고 조용히 성공), 그리고 워크트리 3개 동시 생존으로 인한 V 번호
충돌.

**4. PR 우회 3건.**

최근 5커밋 중 APP-282·APP-288·`f2e117b`가 PR 없이 `dev`에 들어왔습니다(`gh pr list`에 해당
PR 없음, `e07f284`는 부모 둘인 로컬 머지). `dev` push도 CI를 돌리므로 **초록불이 뜹니다.**
빠지는 것은 codex 리뷰 회차, PR 템플릿의 Verification/Impact, 사람의 눈 전부입니다.

하필 APP-288이 `MeetingStatus` 공개 계약 변경 + 위 V17을 담은 커밋인데, **직전 같은 종류
변경(APP-218)에서 codex가 계약 미러 누락을 P1으로 잡았던 자리**입니다.

GitHub 브랜치 보호가 더 싼 해법이지만 이 레포에선 못 씁니다:
`Upgrade to GitHub Pro or make this repository public to enable this feature.` (403)

**5. CI 사각지대.**

- `openapi3` → `normalizeOpenApi3`가 CI에 없습니다. **docs repo와 web으로 미러되는 산출물이
  CI가 한 번도 실행하지 않는 코드 경로에서 나옵니다.** `OpenApi3Normalizer`는 671줄짜리
  직접 짠 코드이고, 자기 단위 테스트는 돌지만 실제 스니펫 36경로를 상대로 도는 경로는
  안 돕니다.
- asyncapi 검증이 CI에 없습니다(수동 명령이라고 명시돼 있음).
- `koverVerify`는 `check`에 물려 CI에서 돌지만 **rule이 0개라 항상 통과**합니다.
- spotless target이 `src/**/*.kt`·`*.gradle.kts`뿐이라 `deploy/`·`application-prod.yml`은
  어떤 도구도 안 봅니다. 테스트도 전부 `@ActiveProfiles("test")`라 prod 프로파일은 한 번도
  로드되지 않습니다. 메트릭 전량 유실(`32e0fef`)이 그 경로로 나갔고, 수정 커밋 본문이 원인을
  자백합니다 — *"delta는 내가 일반론으로 넣은 값이고 이 스택에서 얻는 것이 없었다"*.

### P2

| 결함 | 실측 |
|---|---|
| 중첩 `AGENTS.md` 2개가 성격이 바뀐 루트 `AGENTS.md`를 가리킴 | 루트는 이제 "코드 리뷰를 할 때 지킬 것만" 담음 |
| 소스 주석 3곳이 없는 항목 번호를 가리킴 | `AGENTS.md ④`·`⑤`·`Handler 규칙`. 루트에 번호 목록 없음. 그중 하나가 `ExposedEnumContractTest` — enum 계약의 유일한 안전장치 |
| `CLAUDE.md` 트리가 한 단계 얕음 | `presentation/` 직하 Controller 0개. 실제는 `api`(16)·`ws`(1) |
| `README.md` 수치가 낡았고 스스로 `docs-layout` 금지를 위반 | `*IT` 48 → 실제 50 |
| `code-review/SKILL.md`가 리뷰 기록을 1건으로 셈 | 실제 2건. `소스 위생`·`계약과 미러` 둘은 실측 근거가 있음 |
| `testing.md`가 JUnit 단위 테스트 8개를 배제 | 규칙대로면 멀쩡한 테스트를 변환하게 됨 |
| 단위 테스트 접미어 규칙 없음 | `*IT`가 유일하게 명시된 접미어라 오용 유인 |
| `operator fun invoke` 규약 미문서화 | Service 50개 중 48개가 사용 |
| `MockWebServer` vs `MockRestServiceServer` 미문서화 | APP-217이 그래서 프로덕션까지 감 |
| spec을 언제 쓰나 미정의 | 최근 13개 이슈 중 10개에 spec 없음. 반대로 하나는 381줄 |
| 이슈 생성 시 채울 필드가 미정의 | 상태·assignee만 정해져 있고 project·label·priority는 말이 없음. APP-305를 만들 때 실제로 빠뜨림 |
| Backlog와 Todo를 가르는 기준이 블로커뿐 | 블로커 없는 먼 미래 작업이 전부 Todo로 흘러들어 Todo가 두 번째 backlog가 됨 |
| 엔티티 `protected set` 7곳 누락 | `Session` 5, `User` 2. 정식 경로를 두고 우회가 열림 |
| 한글 없는 Kotest 이름 3건 | `NotificationTest:9`·`WorkspaceInvitationTest:16`·`MdcRequestFilterTest:31` |
| `rtk ` 접두어가 한 문서에만 3줄 | 로컬 전용 래퍼. 하네스 8개 문서에 0건. 없는 환경에선 `command not found` |
| asyncapi message 검증이 opt-in | 18개 전부 지금은 검증되지만, 새 message를 추가해도 아무것도 안 깨짐 |

## 배치 원칙

리뷰어들은 개별로 "이건 hook, 저건 rule, 저건 CI 게이트"를 제안했습니다. 그대로 받으면
rule이 5 → 9개가 되고 hook·CI 스텝·검사가 여럿 붙습니다.

**규칙을 읽고 지킬 수 있는 상대에게는 rule로 끝냅니다.** 장치를 하나 더 세우는 것은 유지
비용과 오탐만 남습니다. 장치를 세울 자격은 둘 중 하나입니다.

| | 기준 |
|---|---|
| 지금 실제로 어기고 있다 | 고칩니다. 재발이 잦을 이유가 있으면 그때 검사를 남깁니다 |
| 드리프트를 잡는다 | "하지 마라"가 아니라 "선언했는데 검증이 없다"처럼 눈으로 세기 어려운 어긋남 |

**그 결과 v002는 새 rule 2개와 문서 정정만 남습니다. hook·CI 게이트·새 검사는 0개입니다.**

| 안 만든 것 | 왜 |
|---|---|
| hook | 그 세션에서만 걸리고(codex·터미널엔 안 걸림) 감싸면 우회되고 오탐을 냅니다. `dev` 직접 push가 실제로 3건 있었지만, 규칙이 적혀 있으면 되는 것에 장치를 세우지 않습니다 |
| CI 게이트 | CI가 이미 5분 16초입니다. 갭이 실재해도 로컬에서 어차피 도는 것을 CI가 또 돌 값이 작습니다 |
| 소스 규약 검사 | 대상 대부분이 현재 위반 0건입니다. 실제 위반은 **검사가 아니라 고치는 것**으로 끝냅니다 |

강제가 정말 필요한 자리가 생기면 **먼저 플랫폼 기능을 봅니다** — 브랜치 보호, `.gitignore`,
기존 도구 설정. 그것으로 안 되는 것만 하네스가 짊어집니다.

새 rule 둘이 rule인 이유는 같습니다 — 코드를 쓰는 **중에** 알아야 하는데 그 시점에 열 skill이
없고, "이 `UPDATE`가 되돌릴 수 있는가"·"이 로그로 재구성이 되는가"를 도구가 판정할 수 없습니다.

## 이 이슈의 범위 — 하네스만

**APP-305는 `harness/`와 그것이 가리키는 문서, 그리고 `.claude/`만 건드립니다.** 코드·테스트·CI
변경은 전부 별도 이슈로 분리했습니다(아래 "분리한 것").

이유는 두 가지입니다. 하나는 diff 성격이 완전히 달라 한 PR에 섞으면 리뷰가 어려워지는 것이고,
다른 하나는 **규칙이 먼저 서야 코드 변경의 근거가 생기는 것**입니다. 예를 들어 "외부 HTTP는
`MockWebServer`만"이라는 규칙이 없으면 `OAuthTokenClientTest` 전환은 취향 문제로 보입니다.

규칙을 먼저 넣으면 한동안 **규칙을 어기는 코드가 레포에 남습니다.** 그 상태를 감수합니다 —
규칙은 다음에 쓰는 코드부터 거는 것이 본래 역할이고, 기존 위반은 분리된 이슈가 정리합니다.
어느 규칙이 아직 위반 중인지는 각 rule에 적지 않고 **분리 이슈가 들고 있습니다** (rule에 적으면
정리된 뒤 낡습니다).

## 무엇을 만드나

### 신설 2개

| 파일 | 분량 | 담는 것 |
|---|---|---|
| `rules/data-migration.md` | ~12줄 | 기존 행의 값을 덮기 전에 원본을 남길 자리를 정한다 / `DROP COLUMN`·값 덮어쓰기는 되돌릴 계획을 SQL 주석에 적는다 / V 번호는 `origin/dev` 최댓값+1이고 브랜치를 파기 전에 확인한다 / `baseline-on-migrate: true`의 의미 |
| `rules/logging.md` | ~25줄 | 로거 선언 형태 / 메시지 형식 / INFO·WARN·ERROR 기준 / 안 남기는 것 |

`rules/logging.md`가 담는 것:

- **선언은 `private val log = LoggerFactory.getLogger(javaClass)`.** 클래스 본문 최상단.
  companion object에 두지 않습니다 — companion에서 `javaClass`는 `Foo$Companion`을 잡습니다.
  Spring 빈은 싱글턴이라 인스턴스 필드 비용이 없습니다. 현재 36/36 파일이 이미 이 형태입니다.
- **메시지는 `한글 동사구: key={}, key={}`.** SLF4J 플레이스홀더를 쓰고 문자열 보간을
  쓰지 않습니다 — 레벨이 꺼져도 문자열이 만들어지고 LogQL이 뽑아 쓸 key=value가 깨집니다.
  `requestId`는 MDC가 자동으로 붙이므로 메시지에 다시 넣지 않습니다.
- **INFO의 기준은 "이 로그만으로 사용자 한 명의 요청을 처음부터 끝까지 재구성할 수 있는가"**
  입니다. 도메인 상태 전이와 **외부 호출 경계**(나갈 때·돌아올 때·소요 ms·상태 코드)를
  남기고, 단순 조회와 루프 안쪽은 남기지 않습니다.
- WARN은 되돌릴 수 있는 이상(재시도·폴백·레이트 리밋), ERROR는 사람이 봐야 하는 예상 못 한
  실패. **스택트레이스는 예상 못 한 실패에만** 붙입니다(APP-206).
- 토큰·시크릿·요청 본문 전체·사용자 콘텐츠 원문을 남기지 않습니다. TSID 식별자는 남깁니다.

실측이 이 rule의 근거입니다. `log.warn` 42건 > `log.info` 23건으로 **정상 흐름보다 문제가 두 배
많이 찍히고**, 로거를 가진 클래스가 400개 중 36개입니다. 결정적으로 **외부 호출 클라이언트 5개
중 4개가 로거조차 없습니다** — APP-217에서 10시간 동안 100% 실패한 `HeymoaAiApi`가 그중
하나입니다.

### rule 수정 4개

| rule | 무엇 |
|---|---|
| `testing.md` | 단위 접미어 `*Test` 명시 / JUnit 허용 범위(Spring 설정·계약 테스트) / **외부 HTTP 상대는 `MockWebServer`만** / CI가 안 보는 경로와 그 파일에 추정값을 넣지 않기 |
| `architecture.md` | `operator fun invoke` 규약 |
| `docs-layout.md` | spec을 언제 쓰나 (임계선 + 없이 간 경우 이슈 댓글 ①에 적기) |
| `issue-tracking.md` | 이슈 생성 시 채울 필드 / Backlog와 Todo 기준 / 이슈 제목 형식 / sub-issue 기준 |

`issue-tracking.md`에 담을 것 넷입니다.

**이슈를 만들 때 채우는 것** — 지금 규칙은 상태와 assignee만 말합니다. 이슈는 보드에서
필터링되어 소비되는데 project가 없으면 스프린트 보드에 안 뜨고, 레포 label이 없으면 레포별
필터에서 사라집니다. **만든 사람만 그 존재를 압니다.**

| 필드 | 값 |
|---|---|
| project | 진행 중 스프린트 |
| label | 레포(`heymoa-server`/`heymoa-web`/`heymoa-ai`) 하나 이상 + 성격(`Feature`/`Bug`/`Improvement`) 하나 |
| assignee | 항상 채움 (기존 규칙) |
| priority | 1 Urgent / 2 High / 3 Medium / 4 Low |

**Backlog와 Todo** — 지금 상태 다이어그램은 `Backlog --> Todo: 블로커가 풀렸습니다`로만
가릅니다. 그 기준이면 블로커 없는 먼 미래 작업이 전부 Todo로 흘러들어 **Todo가 두 번째
backlog**가 됩니다. 기준을 바꿉니다 — **Todo는 곧 할 것만**, 나머지는 Backlog. 바로 착수하는
이슈는 Todo를 거치지 않고 브랜치를 파며 In Progress로 갑니다.

**이슈 제목** — 규칙에 한 글자도 없어 실태가 갈려 있습니다. `bug: ` 접두어를 붙인 것이 5건
(APP-300·299·297·295·294), 안 붙인 것이 그만큼입니다. 그런데 **`Bug` 라벨이 따로 있어** 같은
정보를 두 번 말합니다 — APP-294는 접두어와 라벨을 둘 다, APP-293은 라벨만 달았습니다.

접두어를 버리고 **라벨만** 씁니다. 라벨은 필터링되고 제목 접두어는 안 됩니다. 제목은
**무엇이 잘못됐는지(현상)**를 씁니다 — 해결책은 이슈 본문이 정합니다.

**sub-issue** — 실제로 활발히 쓰는데(APP-301 아래 302·303·304, APP-289 아래 290·291) 규칙이
없습니다. 기준은 이것입니다.

| | 기준 |
|---|---|
| sub-issue | 상위를 끝내려면 **전부** 끝나야 하는 것 |
| 별도 이슈 | 각각 독립적으로 값이 있고 **하나만 해도 되는 것** |

`-design` 접미어는 문서화하지 않습니다. `specs/` 34/34가 그 형태이지만 팀이 정한 것이 아니라
superpowers `brainstorming` 스킬의 기본 경로가 흘러든 것입니다. **결정한 적 없는 관행을
규칙으로 승격시키는 것이 이 작업이 막으려는 실수입니다.** 폴더가 이미 `specs/`·`plans/`로
갈라 있어 접미어가 사는 정보도 없습니다. 새 문서부터 빼고 기존 34개는 안 건드립니다.

### PR 템플릿 정정

`.github/pull_request_template.md`에 죽은 줄이 있습니다. `- Closes #`가 **GitHub 이슈**를
가리키는데 이 레포는 Linear를 씁니다. GitHub 이슈 47건은 전부 레거시(마지막 2026-07-24)이고,
**최근 PR 5/5가 템플릿을 무시하고 Linear 링크를 씁니다.** 실태가 템플릿보다 앞서 있기도
합니다 — 5개 중 3개가 시키지도 않은 부모·선행 관계를 적었습니다.

| 절 | 바꿀 것 |
|---|---|
| Related Issue | `- Closes #` → Linear 링크 + 부모·선행 관계 (실태 추인) |
| Verification | 조건부 2줄 추가 — REST 계약을 건드렸으면 `./gradlew clean openapi3`(경로 수 기재), WebSocket이면 `npx @asyncapi/cli validate`(CI에 없음) |
| Impact | **`계약 미러: docs SHA / web SHA`** 줄 추가. `DB·마이그레이션`에 "되돌릴 방법", `설정·배포`에 "CI가 안 보는 파일이니 배포 후 무엇을 보나" |
| Checklist | "AI가 생성한 내용은 사람이 검토했습니다" → **"`codex exec review --base dev`를 돌리고 P1·P2를 처리했습니다"** |

계약 미러 줄이 codex 리뷰어가 P1으로 지적한 자리입니다 — server CI가 통과해도 docs·web이
낡은 계약으로 남는 경로에 감지기가 하나도 없습니다. SHA를 적게 하면 안 옮긴 것이 드러납니다.

Checklist 교체 이유는 지금 항목이 **거의 전부 AI가 쓰는 레포에서 AI가 스스로 체크하는 칸**이라
항상 체크되고 정보가 0이기 때문입니다. `pr-flow` §4가 이미 codex 리뷰를 지시하는데 템플릿엔
없으니, 그걸로 바꾸면 실제로 돌렸는지가 드러나는 칸이 됩니다.

### 문서 정정 9곳

| 파일 | 정정 |
|---|---|
| `docs/AGENTS.md:135` | 명령 → `./gradlew clean openapi3`, `clean`을 **먼저** 돌린다고 순서 명시, `openapi3`이 `check`를 끌어온다는 사실 1줄 |
| `asyncapi/AGENTS.md:19` | 1 MiB → 48,000 byte. 전송 계층 상한과 분리 |
| `asyncapi/AGENTS.md:34-36` | `rtk ` 제거 |
| 중첩 `AGENTS.md` 2개 3행 | 루트 `AGENTS.md` → `CLAUDE.md`와 `.claude/rules/` |
| 소스 주석 3곳 | 번호가 아니라 절 제목으로 가리킴 |
| `CLAUDE.md` 트리 | 실제 깊이로 |
| `README.md` "대조해서 맞았던 것" | 수치 → 검증 명령 |
| `code-review/SKILL.md` | 렌즈 출처 분리 / "아직 없어" 제거 / `harness/` 절 소제목 분리 |
| `README.md` 전체 | 지도로 되돌림 — 설계 서술을 이 spec으로 옮김 |

### README v002와 심링크

`harness/v002-2026-07-30/`으로 폴더를 올리고 심링크 4개(`.claude/rules`·`.claude/skills`·
`.codex/skills`·`.agents/skills`)를 새 자리로 겁니다. README는 v001 것을 이어받되 두 절을
다시 씁니다. **설계 서술을 담지 않습니다** — rule `docs-layout`이 하네스 안에 설계 문서를
두는 것을 금지하고, v001 README가 그것을 어겨 낡았습니다.

## 분리한 것

아래는 전부 별도 이슈입니다. **여기서 정한 규칙을 코드에 적용하는 작업**이라 순서상 뒤입니다.

| 이슈 | 무엇 | 왜 분리했나 |
|---|---|---|
| **APP-307** | 엔티티 `protected set` 7 · 한글 없는 테스트명 3 · 죽은 `GetWorkspaceMemberService` · `OAuthTokenClientTest` → `MockWebServer`. 검사는 asyncapi 망라성 하나만 | 프로덕션·테스트 코드. 규칙이 먼저 서야 근거가 생김 |
| **APP-311** | 로그 보강 — 외부 클라이언트 4개 + application 계층 | 분량이 크고 `logging.md`가 선행돼야 함 |
| **APP-312** | 브랜치 커버리지 — 17개 클래스, 미커버 342개 중 63% | 성격이 완전히 다름 |

**취소된 것** — APP-306(`/internal` 태그 필터, 판단 유보), APP-308(CI 게이트), APP-309·310(APP-307에 흡수).

### 억지 가드레일을 만들지 않습니다

작업 중 기준을 하나 세웠습니다. **발생 0건인 것을 막는 검사를 새로 만들지 않습니다.** 모델이
규칙을 읽고 지킬 수 있는 것이면 rule에 적는 것으로 끝이고, 거기에 테스트를 더 세우는 것은
유지 비용만 남습니다.

검사를 세울 자격은 둘 중 하나입니다 — **지금 실제로 어기고 있다**, 또는 **드리프트를 잡는다**
("하지 마라"가 아니라 "선언했는데 검증이 없다"처럼 눈으로 세기 어려운 어긋남).

이 기준으로 걷어낸 것:

| 걷어낸 것 | 왜 |
|---|---|
| `SourceConventionTest`의 검사 8개 | `Projections.constructor`·`@DisplayName`·`*IntegrationTest`·`Service→Service`·logger 형태가 전부 **현재 위반 0건**. rule에 적혀 있으면 됩니다. 실제 위반 셋(테스트명·`protected set`·`MockRestServiceServer`)은 **검사가 아니라 고치는 것**으로 끝냅니다 |
| CI의 `build openapi3` · asyncapi 검증 | 갭은 실재합니다(실측: `build`는 normalizer를 안 돌고, 깨뜨리면 `build` exit=0 / `openapi3` exit=1). 그러나 CI가 이미 5분 16초인데 ~2분을 더하고, 로컬에서 계약을 재생성하며 작업하므로 CI가 또 도는 값이 작습니다 |
| CI의 build 산출물 커밋 검사 | `git add -f`를 막는 것. 의도적 강제여야 일어나고 발생 0건. 실수 경로는 `.gitignore`가 막습니다 |
| kover `minBound(90)` | 검사가 아니라 숫자 하한입니다. 정당하게 내려가는 PR을 막고, 그때 가장 쉬운 해결이 **단언 없는 테스트로 숫자를 올리는 것**입니다. 게다가 실제 갭은 LINE이 아니라 BRANCH 78.7%였습니다 |

남긴 검사는 asyncapi message 망라성 하나입니다 — `asyncapi.yml`이 손으로 쓴 원본이라 message를
선언만 하고 테스트를 안 붙여도 아무것도 안 깨집니다. 드리프트 검사입니다.

## 무엇을 일부러 안 하나

| 안 함 | 이유 |
|---|---|
| **ArchUnit** | 그 규칙의 실체가 "이름이 `Service`로 끝나는 클래스끼리의 의존"이라 아키텍처가 아니라 명명 규약을 검사한다. 규약 이름이 바뀌면 조용히 매칭을 멈춰 "검사되고 있다"는 착각만 남는다. Guava·ASM 전이 의존. 현재 위반 0/50. 같은 것을 Kotest 15줄로 산다. `architecture.md`가 `UseCase` 인터페이스를 금지해 ArchUnit이 더 사는 것(인터페이스 뒤의 Service)이 이 레포엔 없다 |
| Konsist | ArchUnit 한 규칙과 중복 |
| Detekt · SonarQube | ktlint와 겹치고 튜닝 비용이 큼 |
| Redocly `recommended` | 현 산출물에서 31 errors / 182 warnings |
| 계약 동기화 bot | 합본 asyncapi + `/internal/**` 변환 때문에 오탐·유지비가 큼 |
| hook 전부 | 그 세션에서만 걸리고 감싸면 우회되고 오탐을 냅니다. `dev` 직접 push는 실제로 3건 있었지만, 규칙이 적혀 있으면 되는 것에 장치를 세우지 않습니다 |
| 시크릿 rule | `.gitignore`가 `.env.*`를 차단(추적되는 건 `.env.example` 1개). 나머지 경로는 실측 사례 없는 추정 |
| ElevenLabs 주간 workflow | 실패 알림 소유자가 없음 |
| `deploy/`에 shellcheck·yamllint | `32e0fef`를 **못 잡음** — 그 compose.yml은 문법이 완벽했고 값이 틀렸음 |
| `/internal` 태그 정리 | 계약 변경이고 3개 레포가 움직임. 판단을 미루기로 하고 취소 |
| WireMock 도입 | `MockWebServer`와 역할이 같은데 Jetty를 끌고 옴. 추가로 사는 것은 순서 무관 매칭과 장애 주입인데, 전자는 손으로 짠 `Dispatcher` 하나로 이미 해결했고 후자는 `SocketPolicy` 사용 0건 |

## 대조하는 법 — 다음 감사가 돌릴 명령

v001 README는 실측 수치를 박아뒀고 그중 하나가 나흘 만에 낡았습니다. 그래서 **무엇이 0이어야
하는지와 세는 명령만** 적고 결과값은 적지 않습니다.

**이 표는 하네스가 아니라 여기 둡니다.** rule `docs-layout`이 하네스 안에 설계 문서를 두는
것을 금지하고, 이 표는 지시가 아니라 감사의 산출물입니다.

"알려진 예외" 칸이 있습니다. 지금 이 표를 돌리면 몇 행이 빨간불인데, 그것이 회귀인지 아직 안
치운 부채인지 구분할 방법이 없으면 감사가 헛돕니다. 이슈가 닫히면 칸을 비웁니다.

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
유지 비용과 오탐만 남깁니다 — 실제로 이 표의 명령을 짜다가 **세 번 틀렸습니다**(`split(";")`
안의 `it("...")`를 잡음, `grep -rn`의 접두어 때문에 주석 제외 실패, `AbstractIntegrationTest`를
위반으로 셈). 규칙이 rule에 적혀 있으면 됩니다.

## 성공 기준

**숫자로 못 적는 항목은 하지 않습니다.**

| 항목 | 검증 |
|---|---|
| 문서 정정 | 정정한 사실마다 재현 명령 1줄, 결과가 문서와 일치 |
| 심링크 | 넷 다 `harness/v002-2026-07-30/` 아래를 가리키고 살아 있음 |
| rule 안의 사실 | 새로 적은 수치·명령이 전부 재현됨 (v001이 여기서 틀렸음) |
| 전체 | `./gradlew spotlessCheck build` — baseline은 이미 green |

문서 작업이라 대부분의 검증이 "적은 사실이 맞는가"입니다. **v001이 실패한 지점이 정확히
여기라서**, 새로 적는 모든 사실 주장에 재현 명령을 붙이고 실제로 돌립니다.

## 순서

1. **문서 정정 9곳** — 새 규칙을 얹기 전에 틀린 사실을 걷어냅니다
2. **`data-migration.md`·`logging.md` 신설**
3. **rule 수정 4개**
4. **README v002 + 심링크 이전**
5. **분리 이슈 갱신** — 범위가 바뀐 것을 이슈에 반영합니다
6. **분리 이슈 6개 생성** — 이 spec의 "분리한 것" 표대로

## 리뷰

`codex exec review --base dev` + **적대적 리뷰어 1개 이상.**

v002는 **하네스가 하네스를 고치는** 작업이라 자기참조 오류가 나기 쉽습니다. 렌즈를 지정합니다.

- v002가 v001의 어떤 사실을 또 낡게 만들었나
- 새 rule이 기존 rule과 충돌하는가
- 새 검사가 오탐을 내는가
- 이 spec이 "안 하기로 한 것"으로 분류한 것 중 실제로는 해야 하는 것이 있는가

**설계 대화 맥락을 주지 않습니다.** 주면 이 문서의 판단에 동조합니다.

## 다음 버전으로 올리는 시점

v001 README가 정한 기준을 유지합니다 — 마일스톤마다, 그리고 `code-review`의 렌즈를 실측으로
갈아끼울 만큼 리뷰 기록이 쌓였을 때. v002에서 렌즈 출처를 부분적으로 실측으로 바꾸므로,
다음 후보는 `fix:`·`revert` 커밋이 쌓였을 때입니다. 이번 감사에서 확정한 P1 다섯 중 셋이
`fix:` 커밋 diff에서 나왔습니다 — 누군가 실제로 밟은 함정이고 커밋 본문이 대개 원인을
자백합니다.
