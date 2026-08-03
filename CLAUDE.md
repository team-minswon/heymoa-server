# heymoa-server

HeyMoa의 백엔드. Kotlin 2.3 + Spring Boot 3.5 + JPA/Querydsl입니다.
HeyMoa는 회의를 기록하고 참여하며 대화를 실제 업무로 연결하는 참여형 AI Agent이고,
server는 **유일한 public edge**입니다 — web이 부르고, ai를 부르고, 채팅 SSE를 passthrough합니다.

## 명령어

```bash
./gradlew spotlessCheck build     # 커밋 전. ktlint가 build를 게이트한다
./gradlew clean openapi3          # REST 계약 생성 → build/api-spec/openapi3.yml
                                  # clean 없으면 옛 스니펫이 섞여 삭제된 경로가 되살아난다
npx --yes @asyncapi/cli validate asyncapi.yml   # WebSocket 계약 검증 (CI에 없다, 수동)
```

**CI(`.github/workflows/ci.yml`)는 2026-08-01부터 잠정 중단입니다** — Actions 사용량이 한도를
넘었고, 같은 둘을 로컬에서 이미 돌리고 있어 자동 실행을 껐습니다(`workflow_dispatch`만 남김).
**이제 게이트는 로컬 `./gradlew spotlessCheck build`뿐입니다.** PR에 빨간불이 안 뜨니 안 돌리고
올리면 아무도 안 잡아줍니다. asyncapi 검증도 마찬가지로 수동입니다.

커버리지 코멘트도 같이 멈춥니다. 원래도 **하한은 없었습니다** — 숫자로 막지 않기로 했습니다(APP-308).

## 커밋과 PR

- 브랜치: `dev`가 기본. 작업은 `feature/app-{Linear번호}-{설명}`에서 하고 **PR로 병합**합니다.
- **커밋 제목**: conventional prefix + 한글 요약 (`feat: 회의 종료 서비스와 분석 잡 생성 추가`)
- **PR 제목**: `[APP-{번호}] 제목` — conventional prefix를 붙이지 않습니다.

두 형식이 다른 것이 자주 틀리는 자리입니다. 절차 전체는 skill
[`pr-flow`](.claude/skills/pr-flow/SKILL.md)에 있습니다.

## 어디에 무엇이 있나

도메인별로 자르고, 그 안에서 계층을 자릅니다.

```
src/main/kotlin/com/heymoa/<도메인>/
  presentation/api/       Controller
  presentation/api/dto/   요청·응답 DTO
  presentation/ws/        WebSocket Controller · 인터셉터
  application/            Service(유스케이스 하나) · Handler(공유 조율) · Dao(조회)
  application/dto/        Command · Result · Projection
  domain/                 엔티티 · 도메인 규칙
  infra/                  Properties · Config · 스케줄러
  infra/persistence/      Repository · Dao 구현
  infra/<외부명>/          외부 연동
```

도메인은 `note` `analysis` `transcription` `auth` `notification` `integration` `agentchat`
`agentcontext` `workspace` `user` `project`이고, 가로지르는 것은 `common`입니다.

의존 방향은 `Service → Handler → Repository/Infra` 한쪽입니다.
**`Service → Service` 직접 호출을 금지합니다.**

| 경로 | 무엇 |
|---|---|
| `asyncapi.yml` | WebSocket 계약 **원본**. 루트에 하나 |
| `build/api-spec/openapi3.yml` | REST 계약 **생성물**. 커밋하지 않습니다 |
| `src/test/kotlin/com/heymoa/support/` | `AbstractIntegrationTest` · `AbstractApiTest` |
| `src/test/kotlin/com/heymoa/support/acceptance/` | `AbstractAcceptanceTest`와 흐름 단계(`*Steps`). 인수 테스트 본체는 `src/test/kotlin/com/heymoa/acceptance/` |
| `src/test/kotlin/com/heymoa/support/fixture/` | 엔티티 저장 fixture(`Fixtures`). 테스트 파일에 `saveXxx` 헬퍼를 새로 만들지 않습니다 |
| `src/test/kotlin/com/heymoa/support/mockserver/` | 공유 `MockWebServer`. `@DynamicPropertySource` 대신 이것을 씁니다 — 컨텍스트가 갈라집니다 |
| `src/test/kotlin/com/heymoa/support/stomp/` | 전사 STOMP 테스트 클라이언트. `ApiTest`와 인수 테스트가 공유합니다 |
| `src/test/kotlin/com/heymoa/support/docs/` | 문서화 테스트 지원 코드. 그 자리의 `AGENTS.md`를 먼저 읽습니다 |

## 읽을 문서

| 무엇을 바꾸나 | 먼저 읽을 것 |
|---|---|
| REST 문서화 테스트·지원 코드 | [`src/test/.../support/docs/AGENTS.md`](src/test/kotlin/com/heymoa/support/docs/AGENTS.md) |
| WebSocket 계약·DTO | [`src/test/.../support/docs/asyncapi/AGENTS.md`](src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md) |
| 공용 계약이 어디가 원본인가 | docs repo(`../docs`) `main`의 `INDEX.md` → 현재 단계 폴더의 `interfaces/api-registry.md` |
| 코드 리뷰 | [`AGENTS.md`](AGENTS.md) + skill [`code-review`](.claude/skills/code-review/SKILL.md) |

## 하네스

항상 걸리는 규칙은 `.claude/rules/`에 있고 매 세션 로드됩니다. 부를 때만 읽는 절차는
`.claude/skills/`입니다. 둘 다 [`harness/v002-2026-07-30/`](harness/v002-2026-07-30/README.md)를
가리키는 심링크입니다. 무엇이 어디 있는지는 그 README에 있습니다.

**hook은 없습니다.** 규칙은 rule에 적혀 있고 지키는 것은 읽는 쪽에 맡깁니다.
