# API 계약과 외부 식별자

## DTO는 presentation에

- 요청·응답 DTO는 presentation 계층에 둡니다. 외부 응답 DTO는 `Response` 접미어입니다.
- application의 `Result`·`Projection`과 domain 모델을 API 응답으로 직접 노출하지 않습니다. Controller가 변환합니다.

**enum은 예외입니다.** 도메인 enum을 응답 DTO의 프로퍼티 타입으로 그대로 씁니다. 대신 외부에
노출되는 enum은 값 집합을 `ExposedEnumContractTest`에 못박아, 값 추가·이름 변경이 **테스트를
깨뜨려 계약 변경임을 드러내게** 합니다. presentation enum을 병행하면 값 하나에 두 곳을 고쳐야
하고, 그 비용으로 사는 것(도메인·계약 어휘의 독립)은 지금 필요하지 않습니다.

외부에 보이면 안 되는 값이 도메인 enum에 생기는 그 시점에, **그 enum만** 분리합니다.
미리 전반에 적용하지 않습니다 (YAGNI).

## 외부 식별자는 TSID

- URL path/query, API 요청·응답, 외부 이벤트에 나가는 식별자는 TSID입니다. 계약에서 **13자리 문자열(`String`)**로 다루고 숫자로 직렬화하지 않습니다.
- Hibernate가 식별자를 생성하는 엔티티는 Hypersistence Utils의 `@Tsid`를 쓰고 컬럼은 `VARCHAR(13)`입니다.
- auto increment나 순차 내부 식별자를 외부 계약에 노출하지 않습니다.
- 내부 전용 식별자까지 TSID로 바꾸지 않습니다. 공개 여부가 애매하면 API 계약을 기준으로 판단합니다 (YAGNI).

## 계약은 코드에서 나옵니다

- REST 계약은 Spring REST Docs + `restdocs-api-spec` 기반 DocsTest로 검증하고 **`./gradlew clean openapi3`**이 `build/api-spec/openapi3.yml`을 만듭니다. build 산출물은 커밋하지 않습니다.
- **`clean`을 빼지 않습니다.** `restdocs-api-spec`은 `build/generated-snippets/`에 남은 스니펫을 전부 긁어모으므로, 엔드포인트를 지운 뒤 `clean` 없이 재생성하면 **삭제된 경로가 계약에 되살아납니다.**
- WebSocket 계약은 루트 `asyncapi.yml`이 원본이고, 실제 presentation DTO 직렬화와 함께 검증합니다.
- **Swagger/springdoc 어노테이션이나 수기 REST OpenAPI YAML을 병행하지 않습니다.** 두 벌이 되면 갈라집니다.

문서화 테스트를 쓰거나 공통 지원 코드를 고치기 전에 그 디렉토리의 안내를 읽습니다. 여기 옮겨
적지 않습니다 — 이미 일할 때 읽히는 자리에 있습니다.

- REST: [`src/test/kotlin/com/heymoa/support/docs/AGENTS.md`](../../../src/test/kotlin/com/heymoa/support/docs/AGENTS.md)
- WebSocket: [`src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md`](../../../src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md)

## docs repo 미러

계약이 바뀌면 docs repo(`team-minswon/docs`)의 미러를 갱신합니다. **깊은 경로를 여기 적지
않습니다** — 2026-07-26에 루트 `contracts/`가 옮겨졌고, 2026-08-02에 또 옮겨졌습니다
(`develop/MVP1/` → `develop/MVP2/`). 여기 경로를 적으면 그때마다 이 파일이 거짓말을 합니다.

진입점은 docs repo `main`의 `INDEX.md`이고, **무엇이 원본이고 무엇이 미러인지의 정본은
그 INDEX가 가리키는 현재 단계 폴더의 `interfaces/api-registry.md`**입니다. 복사 방향을
거기서 확인하고 움직입니다. **docs repo는 브랜치가 `main` 하나입니다**(2026-08-02에 `dev`를
병합하고 지웠습니다) — 예전처럼 어느 브랜치를 봐야 하나 고민할 필요가 없습니다.

주의할 지점 하나 — `asyncapi-web-server.yml`은 **합본**입니다. 전사 STOMP 구간은 이 레포가
원본이라 복사해 넣고, agent 채팅 SSE 구간은 **docs가 원본**이라 덮어쓰지 않습니다.

절차는 skill [`pr-flow`](../skills/pr-flow/SKILL.md)에 있습니다.
