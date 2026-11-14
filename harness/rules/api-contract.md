# API 계약과 외부 식별자

## DTO는 presentation에

- 요청·응답 DTO는 presentation 계층에 둡니다. 외부 응답 DTO는 `Response` 접미어입니다.
- application의 `Result`·`Projection`과 domain 모델은 Controller가 응답 DTO로 변환해 내보냅니다.

**enum은 예외입니다.** 도메인 enum을 응답 DTO의 프로퍼티 타입으로 그대로 씁니다. 대신 외부에
노출되는 enum은 값 집합을 `ExposedEnumContractTest`에 못박아, 값 추가·이름 변경이 **테스트를
깨뜨려 계약 변경임을 드러내게** 합니다. presentation enum을 병행하면 값 하나에 두 곳을 고쳐야
하고, 그 비용으로 사는 것(도메인·계약 어휘의 독립)은 지금 필요하지 않습니다.

외부에 보이면 안 되는 값이 도메인 enum에 생기는 그 시점에 **그 enum만** 분리합니다. 그 전에는
전반에 적용하지 않습니다 (YAGNI).

## 컨트롤러 핸들러는 한 모양으로 씁니다

```kotlin
@PostMapping("/v1/projects/{projectId}/notes")
fun createNote(
    @AuthenticationPrincipal principal: UserPrincipal,
    @PathVariable projectId: String,
    @Valid @RequestBody request: NoteRequest,
): ResponseEntity<AppResponse<NoteResponse>> {
    val result = createNoteService(CreateNoteCommand(principal.userId, projectId, request.title))
    return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(NoteResponse.from(result)))
}
```

- **블록 본문 + `return`.** 표현식 본문(`= ResponseEntity.ok(`)은 인자가 여러 단 꺾여서 무엇을 돌려주는지 보려면 끝까지 내려가야 합니다. 한 줄에 끝나는 private 헬퍼는 예외입니다.
- **반환 타입은 항상 `ResponseEntity<AppResponse<T>>`**. `/internal` 도 같습니다. 타입만 봐도 상태 코드를 아는 것이 요점입니다.
- **포장을 변수로 빼지 않습니다.** `val body = AppResponse.success(response)` 는 한 줄 뒤에 한 번 쓰이고 이름이 값을 안 합니다. 120자를 넘으면 **변환**(`X.from(result)`·`X(list.map(..))`)을 `val response` 로 빼고, 포장은 반환문 안에 둡니다.
- **상태는 넷입니다** — 200 `ok(...)` · 201 `status(HttpStatus.CREATED).body(...)` · 202 `status(HttpStatus.ACCEPTED).body(...)` · 204 `noContent().build()`. 업체가 재전송을 멈추게 하는 webhook 응답과 OAuth 리다이렉트는 프로토콜이 정하므로 여기 안 걸립니다.

**`X.from(result)` 와 생성자를 통일하지 않습니다.** `from` 은 application `Result` 를 옮기는 자리고, `ProjectListResponse(projects.map(ProjectResponse::from))` 처럼 Result 없이 값을 조립하는 자리는 생성자입니다. 통일하면 인자를 그대로 받는 빈 팩토리만 늘어납니다.

## 외부 식별자는 TSID

- URL path/query, API 요청·응답, 외부 이벤트에 나가는 식별자는 TSID입니다. 계약에서 **13자리 문자열(`String`)**로 다룹니다.
- Hibernate가 식별자를 생성하는 엔티티는 Hypersistence Utils의 `@Tsid`를 쓰고 컬럼은 `VARCHAR(13)`입니다.
- 내부 전용 식별자는 그대로 둡니다. 공개 여부가 애매하면 API 계약에 나가는지를 기준으로 판단합니다 (YAGNI).

**강한 규칙** — auto increment나 순차 내부 식별자는 외부 계약에 내보내지 않습니다. 개수와 생성 순서가 그대로 새어 나갑니다.

## 계약은 코드에서 나옵니다

- REST 계약은 Spring REST Docs + `restdocs-api-spec` 기반 DocsTest로 검증하고 **`./gradlew clean openapi3`**이 `build/api-spec/openapi3.yml`을 만듭니다. 문서화 테스트·정규화·생성은 `api` 모듈이 하고(`:api:openapi3`, 산출물은 `api/build/api-spec/`), 루트의 `openapi3` 가 그것을 기존 경로로 복사합니다. 생성물이라 커밋하지 않습니다.
- WebSocket 계약은 루트 `asyncapi.yml`이 원본이고, 실제 presentation DTO 직렬화와 함께 검증합니다. 그 검증(`AsyncApi*`·`*WebSocketDocsTest`)은 realtime 모듈 테스트에 있고, `asyncapi.yml`은 `:realtime:test` 의 입력으로 선언돼 있어 계약만 고쳐도 시험이 다시 돕니다.
- REST 계약을 기술하는 자리는 DocsTest 하나입니다. Swagger·springdoc 어노테이션이나 수기 OpenAPI YAML을 병행하면 두 벌이 되어 갈라집니다.

**강한 규칙** — `clean`을 빼지 않습니다. `restdocs-api-spec`은 `build/generated-snippets/`에 남은 스니펫을 전부 긁어모으므로, 엔드포인트를 지운 뒤 `clean` 없이 재생성하면 **삭제된 경로가 계약에 되살아납니다.**

문서화 테스트를 쓰거나 공통 지원 코드를 고치기 전에 그 디렉토리의 안내를 읽습니다. 여기 옮겨
적지 않습니다 — 이미 일할 때 읽히는 자리에 있습니다.

- REST: [`api/src/test/kotlin/com/heymoa/support/docs/AGENTS.md`](../../api/src/test/kotlin/com/heymoa/support/docs/AGENTS.md)
- WebSocket: [`realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md`](../../realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md)

## docs repo 미러

계약이 바뀌면 docs repo(`team-minswon/docs`)의 미러가 **같은 흐름에서** 움직여야 합니다.
안 옮기면 web이 낡은 계약으로 코드를 생성하고, 그 사실이 한동안 아무 데도 안 드러납니다.

무엇이 원본이고 어느 방향으로 복사하는지, 어느 파일이 docs 원본이라 덮으면 안 되는지는 전부
skill [`pr-flow`](../skills/pr-flow/SKILL.md)에 있습니다. **경로를 여기 적지 않습니다** —
계약 폴더는 두 번 옮겨졌고 또 옮겨집니다.
