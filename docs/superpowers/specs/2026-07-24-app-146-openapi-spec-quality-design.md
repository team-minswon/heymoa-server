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
- `docs/contracts/asyncapi-web-server.yml`의 agent 채팅 SSE 메시지 8개가 `additionalProperties: false`
  없이 열려 있는 것은 **의도된 것**이다. 파일 안에 근거가 적혀 있다 — server는 SSE를 파싱하지 않고
  통과시키므로 heymoa-ai가 필드를 더해도 web까지 그대로 도착하고, web은 모르는 필드를 무시한다.
  전사 STOMP 구간과 규칙이 다른 이유가 이것이며 고치지 않는다.
- 실제 불일치는 따로 있다. SSE 구간의 `chatId`·`approvalId`가 맨 `type: string`인데, 같은 파일이
  `Tsid` 스키마(13자리 Crockford Base32)를 정의하고 있고 REST 계약도 두 값을 그 패턴으로 못박고
  있다. 같은 식별자를 두 계약이 다르게 적는 상태라 `Tsid`를 참조하도록 맞춘다. `messageId`는
  heymoa-ai가 발급하고 server 계약에 근거가 없어 그대로 둔다.

## 설계

### 1. `AppError` 추출 (D4)

`appErrorResponseSchema()`가 통째로 인라인하던 오류 객체를 셋으로 나눈다.

```
AppErrorDetail   { field, message }
AppError         { code, message, details: [AppErrorDetail] | null }
AppErrorResponse { success, data, error: $ref AppError }
```

descriptor metadata 적용이 끝난 **뒤에** 인라인 객체를 컴포넌트로 들어올린다. descriptor는
`error.details[].field` 같은 인라인 경로를 따라 걷기 때문에, 먼저 `$ref`로 바꿔두면 `$ref` 옆에
properties가 다시 생겨 깨진다.

### 2. 「항상 null」 필드 표기 (D1·D2)

성공 응답 envelope의 `error`와 `AppErrorResponse.data`는 런타임에 **항상 null**이다. 표기 후보가
여럿이고 어느 것도 자명하지 않아, 실제 도구 동작을 측정해서 골랐다
(`@openapi-contrib/openapi-schema-to-json-schema` + ajv 검증, orval 8.16 타입 생성, `tsc --strict`).

| 표기 | 검증 | 생성 타입 |
|---|---|---|
| `type: object` + `nullable` (원래 상태) | 임의 객체도 통과 | `{ [key: string]: unknown } \| null` |
| `nullable`만 | **아무 값이나 통과** (빈 스키마) | `unknown \| null` |
| `allOf: [$ref AppError]` + `nullable` | **null이 거부됨** — 자기 응답을 위반 | `AppError \| null` |
| **`nullable` + `enum: [null]`** | **null만 통과** | **`null`** |

마지막만 두 축 모두에서 정확하다. 생성기가 값 없는 const를 파일 하나로 만들지만 그 타입은
`never | null`, 즉 `null`로 접힌다.

`allOf` 안은 표준 변환에서 그대로 남기 때문에 바깥 `nullable`이 null을 허용해도 `AppError`의
`type: object`가 null을 거부한다. OpenAPI 3.0에서 nullable `$ref`를 쓰는 흔한 관용구지만,
「항상 null」인 필드에는 계약이 자기 응답을 위반하게 만든다.

`applyDescriptorType`의 `NULL → object` 분기는 **그대로 둔다**. 그 분기는 후처리가 찾아낼 placeholder를
놓는 역할이고, 지우면 `error`가 `type: string`으로 떨어져 더 나빠진다. 후처리로 덮는 쪽이 diff가 작고
기존 정규화 단계들과 형태가 같다.

### 3. 누락된 `requestSchema` (D3)

`WorkspaceInvitationControllerDocsTest`의 초대 생성 operation에
`.requestSchema(Schema("CreateWorkspaceInvitationRequest"))`를 추가한다.

성공 테스트 하나에만 붙여서는 부족하다. 그 operation의 문서 리소스 7개가 모두 요청 본문을
보내는데, 하나라도 request schema 이름을 선언하지 않으면 restdocs-api-spec이 경로 + 해시로
이름을 지어내고 그쪽이 이긴다. 6곳에 복사돼 있던 `resourceDetails`를 `createInvitationResource`
헬퍼로 묶어 한 곳에서 선언한다.

### 4. example 보충 (D5)

DocsTest 쪽: `StartTranscriptionSessionResponse`의 `startedAt`·`endedAt`·`endReason`,
`AgentChatV2Response.workspaceId`, `AgentChatV2NullableResponse.noteId`,
`AnalysisResultResponse`의 `overview`·`insights`·`actionItems`·`errorCode`·`errorMessage`.
normalizer 쪽: `AppError.code`·`message`, `AnalysisSucceededCallback` / `AnalysisFailedCallback`.

값은 `DocsFixtures` 고정값을 쓴다. 동적 시각·난수는 쓰지 않는다.

### 5. 계약 미러 반영

- `docs/contracts/openapi3-server.yml` ← 재생성한 `build/api-spec/openapi3.yml` (헤더 주석 2줄 유지)
- `docs/contracts/asyncapi-web-server.yml` ← SSE 구간의 `chatId`·`approvalId`를 `Tsid` 참조로 교정
  (설명이 붙은 곳은 draft-07에서 `$ref` 형제가 무시되므로 `allOf`로 감싼다)

## 범위 밖

| 항목 | 이유 |
|---|---|
| `nullable: false` 제거 | OpenAPI 3.0 기본값이라 의미 없는 반복이지만, 제거하면 diff가 수백 줄 늘어 이번 변경이 묻힌다. 별도 이슈. |
| root `tags: []` 채우기 | 문서 가독성만 올린다. 별도 이슈. |
| heymoa-web 미러 갱신 + orval 재생성 | repo와 머지 워크플로우가 다르고, 생성 타입 30개 이상을 바꾸는 파괴적 변경이다. 후속 이슈로 분리하고 이 이슈에 blocking 관계로 건다. |

## 검증

1. `OpenApi3NormalizerTest`에 실패하는 테스트를 먼저 추가한다.
   - envelope `error`와 `AppErrorResponse.data`가 `enum: [null]`로 좁혀진다
   - `AppErrorResponse.error`가 `AppError`를, `AppError.details.items`가 `AppErrorDetail`을 참조한다
   - 결과 스펙에 properties 없는 `type: object`가 없다
   - 자동생성 스키마 이름(경로 + 숫자 해시)이 없다
2. `./gradlew test spotlessCheck openapi3`
3. 표준 변환기 + ajv로 계약이 실제 응답을 받아들이는지 인스턴스 검증한다 — 성공 envelope 30개의
   `error`가 null만 허용하고 객체·문자열·`AppError` 형태를 거부하는지, `AppErrorResponse`가 실제
   오류 본문을 통과시키고 `data`가 non-null이면 거부하는지.
4. 스크래치패드의 임시 orval 설정으로 타입을 생성해 실측한다. heymoa-web 파일은 건드리지 않는다.
   `tsc --strict`로 `error`가 정확히 `null`로 접히는지 확인한다.
5. `npx --yes @asyncapi/cli validate` (asyncapi 3종)
6. codex CLI 상호 리뷰

### 측정 결과

| 지표 | 전 | 후 |
|---|---|---|
| orval 생성 모델 | 167 | 136 |
| `{ [key: string]: unknown }` 타입 | 31 | 0 |
| properties 없는 `type: object` | 31 | 0 |
| 자동생성 스키마 이름 | 1 | 0 |
| example 누락 필드 | 12 | 0 |

## 알려진 갭

이 변경이 머지되어도 heymoa-web의 생성 타입은 후속 이슈가 붙기 전까지 낡은 상태로 남는다.
계약 사본 3벌(server 산출물 / docs 미러 / web 미러) 중 web만 뒤처지는 구간이 생긴다는 뜻이며,
후속 이슈를 blocking으로 걸어 그 창을 짧게 유지한다.
