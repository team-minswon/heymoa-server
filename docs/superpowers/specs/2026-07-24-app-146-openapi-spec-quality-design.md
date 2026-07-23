# APP-146 — 문서화 테스트 결과 OpenAPI 스펙 품질 교정

- Linear: [APP-146](https://linear.app/minswon/issue/APP-146)
- 브랜치: `feature/app-146-openapi-스펙-품질-교정`
- 대상: `heymoa-server` 문서화 테스트 지원 코드 + `team-minswon/docs` 계약 미러

## 문제

`./gradlew openapi3` 산출물(`build/api-spec/openapi3.yml`, 6488줄 / 37 path / 44 schema)에
클라이언트 코드 생성기를 망가뜨리는 스키마가 남아 있다. 추정이 아니라 heymoa-web의 orval 생성물로
피해를 실제 확인했다.

| # | 결함 | 개수 | 근본 원인 | 확인된 피해 |
|---|---|---|---|---|
| D1 | 성공 응답 `error`가 맨 `type: object` | 30 | `AppResponseDocumentation.successResponseFields`가 `error`를 `JsonFieldType.NULL`로 선언 → `OpenApi3Normalizer.applyDescriptorType`이 필드 이름을 보고 `object`를 부여 | `NoteResponseError = { [key: string]: unknown } \| null` 형태 타입 30개 |
| D2 | `AppErrorResponse.data`가 맨 `type: object` | 1 | normalizer `appErrorResponseSchema()` 수기 정의 | `AppErrorResponseData = { [key: string]: unknown } \| null` |
| D3 | 스키마 이름 `v1-workspaces-workspaceId-invitations1055786918` | 1 | `WorkspaceInvitationControllerDocsTest`가 `responseSchema`는 15곳 모두 지정했으나 `requestSchema`만 누락 → restdocs-api-spec이 경로+해시로 이름을 지어냄 | `V1WorkspacesWorkspaceIdInvitations1055786918.ts`가 heymoa-web에 실제 생성됨 |
| D4 | `AppError` 공통 스키마 부재 | — | 오류 객체가 `AppErrorResponse` 안에만 인라인으로 존재 | 성공 응답이 오류 타입을 재사용할 대상이 없음 |
| D5 | example 누락 필드 | 12 | nullable 필드와 callback 스키마에 example 미기록. `support/docs/AGENTS.md` 체크리스트 위반 | orval `mock.useExamples: true`라 MSW 목이 faker 난수를 뱉음 |

D1이 30건인 것은 스타일 문제가 아니다. `AppResponse` envelope을 쓰는 모든 성공 응답이 해당되므로
사실상 공개 REST 계약 전체가 오류 필드를 `unknown` 맵으로 노출하고 있다.

### AsyncAPI 검토

- `heymoa-server/asyncapi.yml` (391줄) — **결함 없음**. 모든 payload가 `additionalProperties: false`로
  닫혀 있고 bare object 0건. 이번 작업에서 변경하지 않는다.
- `docs/contracts/asyncapi-web-server.yml` — agent 채팅 SSE 메시지 8개(`MessageStart`, `Token`,
  `ToolCallStart`, `ToolApprovalRequest`, `ToolApprovalResolved`, `ToolCallResult`, `MessageEnd`,
  `Error`)가 `additionalProperties: false` 없이 열려 있다. 같은 파일의 전사 STOMP 구간은 전부 닫혀
  있어 규칙이 반쪽만 적용된 상태다. `support/docs/asyncapi/AGENTS.md`가 명시적으로 요구하는 규칙이며,
  이 구간의 원본은 docs repo이므로 거기서 고친다.

## 설계

### 1. `AppError` 추출과 envelope `error` 치환 (D1·D2·D4)

`appErrorResponseSchema()`가 통째로 인라인하던 오류 객체를 셋으로 나눈다.

```
AppErrorDetail   { field, message }
AppError         { code, message, details: [AppErrorDetail] | null }
AppErrorResponse { success, data, error: $ref AppError }
```

그리고 `normalizeEventStreamSchemas`와 같은 형태의 후처리 단계 하나를 추가한다 — 응답 스키마의
최상위 `error` property가 properties 없는 `type: object`이면 다음으로 치환하고 `description`은 보존한다.

```yaml
error:
  allOf: [{ $ref: '#/components/schemas/AppError' }]
  nullable: true
```

OpenAPI 3.0에서는 `$ref` 옆에 `nullable`을 둘 수 없어 `allOf` 한 겹이 필요하다.
결과 타입은 `AppError | null`이 되어 성공 응답과 오류 응답의 `error`가 같은 타입을 공유한다.

`applyDescriptorType`의 `NULL → object` 분기는 **그대로 둔다**. 그 분기는 후처리가 찾아낼 placeholder를
놓는 역할이고, 지우면 `error`가 `type: string`으로 떨어져 더 나빠진다. 후처리로 덮는 쪽이 diff가 작고
기존 정규화 단계들과 형태가 같다.

`AppErrorResponse.data`(D2)는 공유할 타입이 없고 오류 시 항상 null이다. OpenAPI 3.0에서 「항상 null」에
가장 가까운 표현으로 닫는다.

```yaml
data:
  type: object
  properties: {}
  additionalProperties: false
  nullable: true
```

### 2. 누락된 `requestSchema` (D3)

`WorkspaceInvitationControllerDocsTest`의 초대 생성 operation에
`.requestSchema(Schema("CreateWorkspaceInvitationRequest"))`를 추가한다. 전 DocsTest에서 같은 누락이
더 있는지 재점검한다 — 현재 스펙의 자동생성 이름이 1건뿐이므로 이 하나일 가능성이 높다.

### 3. example 보충 (D5)

DocsTest 쪽: `StartTranscriptionSessionResponse`의 `startedAt`·`endedAt`·`endReason`,
`AgentChatV2Response.workspaceId`, `AgentChatV2NullableResponse.noteId`,
`AnalysisResultResponse`의 `overview`·`insights`·`actionItems`·`errorCode`·`errorMessage`.
normalizer 쪽: `AppError.code`·`message`, `AnalysisSucceededCallback` / `AnalysisFailedCallback`.

값은 `DocsFixtures` 고정값을 쓴다. 동적 시각·난수는 쓰지 않는다.

### 4. 계약 미러 반영

- `docs/contracts/openapi3-server.yml` ← 재생성한 `build/api-spec/openapi3.yml` (헤더 주석 2줄 유지)
- `docs/contracts/asyncapi-web-server.yml` ← SSE 메시지 8개에 `additionalProperties: false` 추가

## 범위 밖

| 항목 | 이유 |
|---|---|
| `nullable: false` 제거 | OpenAPI 3.0 기본값이라 의미 없는 반복이지만, 제거하면 diff가 수백 줄 늘어 이번 변경이 묻힌다. 별도 이슈. |
| root `tags: []` 채우기 | 문서 가독성만 올린다. 별도 이슈. |
| heymoa-web 미러 갱신 + orval 재생성 | repo와 머지 워크플로우가 다르고, 생성 타입 30개 이상을 바꾸는 파괴적 변경이다. 후속 이슈로 분리하고 이 이슈에 blocking 관계로 건다. |

## 검증

1. `OpenApi3NormalizerTest`에 실패하는 테스트를 먼저 추가한다.
   - envelope `error`가 `AppError`를 참조한다
   - 결과 스펙에 properties 없는 `type: object`가 없다
   - 자동생성 스키마 이름(경로 + 숫자 해시)이 없다
2. `./gradlew test spotlessCheck openapi3`
3. 스크래치패드의 임시 orval 설정으로 새 스펙에서 타입을 생성해 `AppError | null`이 나오고
   `V1WorkspacesWorkspaceIdInvitations1055786918`이 사라지는지 실측한다. heymoa-web 파일은 건드리지 않는다.
4. `npx --yes @asyncapi/cli validate` (asyncapi 3종)
5. codex CLI 상호 리뷰

## 알려진 갭

이 변경이 머지되어도 heymoa-web의 생성 타입은 후속 이슈가 붙기 전까지 낡은 상태로 남는다.
계약 사본 3벌(server 산출물 / docs 미러 / web 미러) 중 web만 뒤처지는 구간이 생긴다는 뜻이며,
후속 이슈를 blocking으로 걸어 그 창을 짧게 유지한다.
