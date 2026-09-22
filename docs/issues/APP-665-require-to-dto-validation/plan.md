# 사용자 입력 검증을 DTO 로 모으고 핸들러에서 IllegalArgumentException 을 뺀다

- 이슈: [APP-665](https://linear.app/minswon/issue/APP-665)
- spec: docs `origin/docs/app-665/require-to-dto-validation:projects/_미분류/APP-665/spec.md` @ `e645e90`
- 프로젝트 브랜치: 없음 (이슈에 프로젝트가 없다. APP-662 와 같은 모양으로 integration 에 직접 들어간다)
- APP 브랜치: `feature/app-665/require-to-dto-validation` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash. PR 제목은 `[APP-665] …`. CI 가 PR 에서 같은 검증을 돈다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** 상태 코드와 `error.code` 가 그대로다. 400 응답의 `details` 에 필드가 실리게 되는데, 그건 이미 다른 검증 실패와 같은 모양이고 계약에 `details` 자리가 있다. `clean openapi3` diff 0 으로 확인한다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | `require(` 106곳은 `grep` 으로 센 것이고, 갈래별 분류는 조건식을 전수로 뽑아 확인했다. 「30일 0건」은 Loki 다. **전각 공백 구멍은 아직 추정이다** — `@NotBlank` 가 Java `trim()` 기준이라는 것과 `singleLine` 이 Kotlin `trim()` 이라는 것에서 나온 추론이고, 단계 1 의 검사가 빨간 것을 눈으로 봐야 사실이 된다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 바꾸는 DTO 여섯의 컨트롤러는 전부 `@Valid` 를 이미 붙이고 있다(확인함). `@RequestBody` 인데 `@Valid` 가 없는 셋은 원문 `String` 콜백·웹훅이라 해당 없다. STOMP 경로는 이 핸들러를 안 거친다. 마이그레이션 없음. 도메인 `require` 는 하나도 안 지운다 |
| 되돌리기 | 복구 비용은 얼마인가 | **커밋 revert 로 끝난다.** 데이터·스키마 변경 없음 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | spec 에 열린 질문이 없다. 받은 위험(못 찾은 구멍이 500 이 되는 것)은 spec 「실패와 되돌리기」에 적혀 있다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `common/presentation/api/validation/NormalizedNotBlank.kt` | (신규) | 제약 애노테이션과 검증기. 도메인의 `singleLine` 을 그대로 불러 「정규화 뒤에도 남는가」를 판정한다 |
| `workspace/presentation/api/dto/CreateWorkspaceRequest.kt` | `name` 은 `@NotBlank` 뿐, `description` 은 제약 없음 | `name` 은 `@NormalizedNotBlank` + `@Size(max = Workspace.MAX_NAME_LENGTH)`, `description` 은 `@Size(max = Workspace.MAX_DESCRIPTION_LENGTH)` |
| `workspace/presentation/api/dto/UpdateWorkspaceRequest.kt` | 같음 | 같음 |
| `note/presentation/api/dto/NoteRequest.kt` | `@NotBlank` + `@Size` | `@NotBlank` → `@NormalizedNotBlank` |
| `project/presentation/api/dto/ProjectRequest.kt` | 같음 | 같음 |
| `note/presentation/api/dto/NoteGuestParticipantRequest.kt` | 같음 | 같음. KDoc 의 「handler가 400으로 받지만」 문장이 낡으므로 고친다 |
| `agentchat/presentation/api/dto/AgentChatRequests.kt` | `message` 가 `@NotBlank` | `@NormalizedNotBlank` |
| `note/presentation/api/dto/NoteAgendaRequest.kt` | `@AssertTrue` 로 직접 막음 | `@NormalizedNotBlank` 로 바꿔 판정을 한 곳에 모은다 |
| `common/presentation/api/GlobalExceptionHandler.kt` | `handleBadRequest` 가 `IllegalArgumentException` 을 받음 | 뺀다. 캐치올 500 + ERROR 로 간다 |
| `harness/rules/exception-handling.md` | ⚠️ 문단이 「아직 못 지운다」 | 지금 상태로 고친다 |

배치 결정: 제약 애노테이션은 `common/presentation/api/validation/` 에 둔다. 신뢰 경계의 첫 관문이라 presentation 이고, 도메인의 `singleLine` 을 부르는 방향(presentation → domain)은 허용된 방향이다. 도메인에 두면 도메인이 Jakarta Validation 을 알게 된다.

## 순서

각 단계는 테스트를 먼저 쓰고 빨간 것을 본 뒤 초록으로 만든다.

### 1. 전각 공백이 실제로 통과하는지 눈으로 본다

- 바꾸는 것: `NormalizedNotBlankTest`(신규, Kotest) — 표준 `@NotBlank` 검증기가 `"　"`(U+3000) 를 **통과시키고** 도메인 `singleLine("　")` 은 빈 문자열이 되는 것을 단언한다. 추정을 사실로 바꾸는 단계다. 이어서 `@NormalizedNotBlank` 와 검증기를 만들어 그것이 막는 것까지 단언한다
- 검증: `./gradlew test --tests '*NormalizedNotBlankTest*'`
- 되돌리기: 이 커밋만 revert

### 2. DTO 여섯에 제약을 채운다

- 바꾸는 것: `WorkspaceControllerDocsTest`(또는 `ApiTest`)에 101자 이름·상한 넘는 설명이 400 이고 응답 `details` 에 필드가 실리는 검사를 더한다. 전각 공백 이름·제목이 400 인 검사도 더한다. 그다음 DTO 여섯을 고친다. `NoteAgendaRequest` 의 `@AssertTrue` 를 새 애노테이션으로 바꾼다
- 검증: `./gradlew test --tests '*Workspace*' --tests '*Note*' --tests '*Project*' --tests '*AgentChat*'`
- 되돌리기: 커밋 revert

### 3. 핸들러에서 뺀다

- 바꾸는 것: `GlobalExceptionHandlerLevelTest` 의 「도메인 require 실패가 INFO 400 이다」를 「500 ERROR 다」로 뒤집는다. 핸들러의 `@ExceptionHandler` 목록에서 `IllegalArgumentException` 을 뺀다. KDoc 에서 그 문장을 지운다
- 검증: `./gradlew test --tests '*GlobalExceptionHandler*'`
- 되돌리기: 커밋 revert

### 4. 규칙 문서를 지금 상태로

- 바꾸는 것: `harness/rules/exception-handling.md` 의 ⚠️ 문단을 「사용자 입력은 DTO 가 막는다. 도메인 `require` 는 불변식이고 터지면 500」으로 고친다
- 검증: 없음 (문서)
- 되돌리기: 커밋 revert

### 5. 계약 확인

- 바꾸는 것: 없음. `./gradlew clean openapi3` 결과를 docs 미러와 diff. 0 이어야 한다
- 검증: `./gradlew clean openapi3 && diff build/api-spec/openapi3.yml ../../docs/contracts/specs/openapi3-server.yml`

## 마지막 관문

`./gradlew spotlessCheck build` 를 5 가 끝난 뒤 한 번 통째로 돈다. 그다음 `codex exec review --base dev` 와 적대적 리뷰 에이전트를 돌리고 P1·P2 를 고친 뒤 PR 을 연다. CI 가 PR 에서 같은 검증을 다시 돈다.

## 안 하는 것

- 도메인 `require` 를 지우거나 `BaseException` 으로 바꾸는 것. spec 「검토한 다른 안」이 이유를 적었다
- `check`·`requireNotNull` — 이미 500 이다
- 채팅 메시지 길이 상한. 지금 도메인에도 없고 이 이슈의 구멍이 아니다
- 나머지 `require` 100곳. 분류로 사용자에게 안 닿는 것을 확인했다
