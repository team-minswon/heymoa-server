# Heymoa Server Custom Rules & Guidelines

이 문서는 `heymoa-server` 프로젝트 내에서 개발을 수행할 때 에이전트가 반드시 준수해야 하는 공통 아키텍처 규칙 및 테스트 가이드라인입니다. (이 규칙은 오직 서버 프로젝트 내에서만 적용되며, heymoa-web 등 다른 서브 프로젝트에는 적용되지 않습니다.)

---

## 1. 아키텍처 규칙 (Architecture Rules)

### ① 단일 기능 서비스 패턴 (Single-purpose Service Pattern)
- 각 서비스 클래스는 오직 **하나의 유스케이스(책임)**만 담당합니다.
- 스프링 빈 (`@Service`)으로 직접 선언하며, 접미사는 **`Service`**로 하고 동사형 접두어를 붙여 명명합니다.
  - 예: `CreateAnalysisReceiptService`, `GetAnalysisReceiptService`
- 불필요한 보일러플레이트 방지를 위해 `UseCase` 인터페이스는 별도로 두지 않고, 서비스 클래스 구현체를 직접 작성하여 주입받아 사용합니다 (YAGNI).

### ② 의존성 격리 규칙 (Dependency Rules)
- **`Service ➔ Service` 간의 직접 호출은 절대 금지**합니다. (순환 참조 방지 및 결합도 최소화)
- 여러 유스케이스 서비스가 공유해야 하는 공통 로직이나 컨트롤러에 직접 노출되지 않는 부가적/재사용 로직은 반드시 **`Handler` (Application 계층 내 재사용/조율 컴포넌트)** 계층으로 위임합니다.
- 이에 따라 **`Service ➔ Handler ➔ Repository/Infra`** 의 단방향 의존성 흐름을 엄격히 준수합니다.

### ③ 조회 DAO 규칙 (Query DAO Rules)
- 목록, 상세 조합, 통계 요약처럼 화면 조회에 최적화된 코드는 **Repository가 아니라 `Dao`/`QueryDao`** 로 분리합니다.
- 조회 DAO 구현은 기본적으로 **Querydsl `JPAQueryFactory`** 를 사용합니다.
- Querydsl DTO projection은 문자열/생성자 매칭 오류를 줄이기 위해 **`Projections.constructor(...)`를 사용하지 않고 `@QueryProjection` 기반 Q DTO** 를 사용합니다.
- 조회 DAO는 상태 변경, aggregate row 생성, 외부 HTTP 호출 같은 side effect를 만들지 않습니다.

### ④ API 계약 규칙 (API Contract Rules)
- API 요청·응답 DTO는 **presentation 계층**에 둡니다.
- 외부 응답 DTO는 **`Response`** 접미사로 명명합니다.
- application의 `Result`, `Projection` 및 domain 모델을 API 응답으로 직접 노출하지 않습니다.
- 위 규칙은 **enum에 적용하지 않습니다** — 도메인 enum을 응답 DTO의 프로퍼티 타입으로 그대로 씁니다. 대신 외부에 노출되는 enum은 값 집합을 `ExposedEnumContractTest`에 못박아, 값 추가·이름 변경이 **테스트를 깨뜨려 계약 변경임을 드러내게** 합니다. presentation enum을 병행하면 값 하나에 두 곳을 고쳐야 하고, 그 비용으로 사는 것(도메인·계약 어휘의 독립)은 지금 필요하지 않습니다.
- 외부에 보이면 안 되는 값이 도메인 enum에 생기는 시점에, **그 enum만** presentation enum으로 분리합니다. 저장소 전반에 미리 적용하지 않습니다 (YAGNI).
- Controller에서 application 결과를 presentation 응답 DTO로 변환합니다.
- REST 계약은 Spring REST Docs와 `restdocs-api-spec` 기반 DocsTest로 검증하고, `build/api-spec/openapi3.yml`을 생성합니다.
- WebSocket 계약은 저장소 루트의 `asyncapi.yml`을 소스로 관리하고 실제 presentation DTO 직렬화와 함께 검증합니다.
- Swagger/springdoc 어노테이션이나 수동 REST OpenAPI YAML을 병행하지 않습니다.

### ⑤ 외부 식별자 규칙 (Public Identifier Rules)
- URL path/query, API 요청·응답, 외부 이벤트 등 **시스템 외부에 노출되는 식별자는 TSID를 사용**합니다.
- 외부 식별자는 API 계약에서 **13자리 TSID 문자열(`String`)**로 처리하며 숫자 타입으로 직렬화하지 않습니다.
- Hibernate가 식별자를 생성하는 엔티티는 Hypersistence Utils의 **`@Tsid`** 를 사용하고, DB 컬럼은 **`VARCHAR(13)`** 으로 매핑합니다.
- auto increment 값이나 순차적인 내부 식별자를 외부 계약에 직접 노출하지 않습니다.
- 외부 노출 가능성이 없는 내부 전용 식별자까지 TSID로 변경하지 않으며, 공개 여부가 불분명하면 API 계약을 기준으로 먼저 판단합니다 (YAGNI).

### ⑥ 엔티티 생성 및 상태 캡슐화 규칙 (Entity Construction & Encapsulation Rules)
- 생성 시 불변식 검증이나 정규화가 필요한 엔티티는 주 생성자를 `private`으로 선언하고 의미 있는 정적 팩토리 메서드로 생성합니다.
- JPA 영속 프로퍼티는 도메인 의미가 드러나는 이름을 사용하고, public setter를 노출하지 않습니다. 변경이 필요하면 Hibernate 프록시가 getter를 오버라이드할 수 있도록 `protected set`으로 제한합니다.
- `allOpen`이 `@Entity` 프로퍼티를 open으로 변환하도록 영속 프로퍼티에 `final`을 명시하지 않습니다.
- private 생성자 내부의 영속 프로퍼티 초기화 시점에 검증과 정규화를 적용해 모든 정적 팩토리 경로가 불변식을 지키도록 합니다.
- 상태 변경은 검증과 정규화를 수행하는 도메인 메서드를 통해서만 처리합니다.
- Hibernate용 기본 생성자를 애플리케이션 생성 API로 사용하지 않습니다.

---

## 2. 테스트 가이드라인 (Test Guidelines)

### ① 테스트 기술 스택
- **단위 테스트 (Unit Test)**: Kotest (`DescribeSpec`) 및 MockK 라이브러리를 사용합니다.
- **통합/E2E 테스트 (Integration & E2E Test)**: JUnit 5를 활용하되, 리포지토리에 선언된 공통 추상 클래스인 `AbstractIntegrationTest` 또는 `AbstractE2eTest`를 확장하여 작성합니다.
- 통합 테스트 클래스와 파일은 **테스트 대상 클래스의 기존 이름에 `IT`**를 붙여 명명합니다. (`OAuth2LoginService` → `OAuth2LoginServiceIT`, `AccountRepository` → `AccountRepositoryIT`)
- E2E 테스트 클래스와 파일은 **테스트 대상 클래스의 기존 이름에 `E2eTest`**를 붙여 명명합니다. (`WorkspaceController` → `WorkspaceControllerE2eTest`)
- `*IntegrationTest` 접미사나 테스트 대상 클래스명을 생략한 축약형은 사용하지 않습니다.
- JUnit 기반 통합 테스트의 값·예외 검증은 AssertJ의 **`assertThat`**, **`assertThatThrownBy`** 를 사용합니다.
- JUnit 테스트 메서드에 `@DisplayName`을 사용하지 않고, Kotlin backtick을 사용한 **한글 메서드명**으로 의도를 표현합니다.

### ② REST Docs 및 OpenAPI 문서화
- Controller 문서화 테스트를 작성하거나 공통 지원 코드를 수정하기 전에 **`src/test/kotlin/com/heymoa/support/docs/AGENTS.md`** 를 읽고 지원 코드의 역할, 작성 순서, 계약 표현 및 검증 규칙을 준수합니다.
- REST Docs 기반 Controller 문서화 테스트는 **`XxxControllerDocsTest`** 로 명명하고 대상 Controller 하나만 `@WebMvcTest(XxxController::class)`에 포함합니다.
- 공통 문서화 지원 코드는 **`src/test/kotlin/com/heymoa/support/docs`** 에 둡니다.
- API별 성공, 요청 검증 400, 인증 401, 실제 인가 403, 명시적인 핵심 업무 예외만 문서화하며 일반 500과 발생하지 않는 가상 예외는 제외합니다.
- 문서 식별자는 `{operationId}_Success`, `{operationId}_{ExceptionName}`, `{operationId}_Unauthorized`, `{operationId}_Forbidden`, `{operationId}_BadRequest` 형식을 사용합니다.
- field와 parameter는 required/optional과 nullable을 구분하고 실제 example, enum, format, pattern, 길이 및 범위 제약을 기록합니다.
- OpenAPI 최종 산출물은 `./gradlew openapi3`으로 **`build/api-spec/openapi3.yml`** 에 생성하며 build 산출물을 Git에 커밋하지 않습니다.

### ③ WebSocket 및 AsyncAPI 문서화
- WebSocket 계약이나 DTO를 변경하기 전에 **`src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md`** 를 읽습니다.
- AsyncAPI 원본은 저장소 루트의 **`asyncapi.yml`** 하나로 관리하며 실제 DTO를 직렬화하는 `XxxWebSocketDocsTest`로 message schema와 example을 검증합니다.
- message마다 required/nullable, enum, pattern, 범위, 구체적 example을 기록하고 binary frame의 media type, encoding, 크기 제한도 명시합니다.
- 인증 cookie와 Origin 요구사항, 메시지 순서, timeout, terminal event 및 WebSocket close code를 실제 구현과 일치시킵니다.
- `asyncapi.yml`은 `npx --yes @asyncapi/cli validate asyncapi.yml`로 검증합니다.

### ④ 테스트 중요도 우선순위 (Focus Points)
- 사소한 Getter/Setter 또는 보일러플레이트 코드에 대한 의미 없는 테스트는 전면 배제합니다 (YAGNI).
- 아래의 **핵심 영역에 집중하여 테스트**를 추가하고 보강합니다:
  - **동시성(Concurrency) 제어**: 비관적 락(Lock) 획득 및 데이터 누수 방지 테스트
  - **분기 흐름**: 멱등성 및 레이트 리밋의 엣지 케이스 분기 흐름 테스트
  - **핵심 흐름 (End-to-End)**: API 진입부터 백그라운드 Worker 접수까지의 핵심 워크플로우 테스트
- 모든 테스트 메서드(또는 Kotest 스펙 명칭)는 **한글 명명 규칙**을 준수하여 작성합니다.

---

## 3. Git / PR 규칙 (Git & PR Rules)

### ① 브랜치와 커밋
- 기본 브랜치는 **`dev`** 입니다. 작업은 `feature/app-{Linear번호}-{설명}` 브랜치에서 하고 PR로 병합합니다.
- 커밋 제목은 **conventional commit prefix + 한글 요약** 형식을 사용합니다. (`feat: 회의 종료 서비스와 분석 잡 생성 추가`, `fix: ...`, `test: ...`, `style: ...`, `docs: ...`)
- 커밋 전 `./gradlew spotlessCheck`를 통과해야 합니다 (ktlint가 `build`를 게이트).

### ② PR
- PR 제목은 **`[APP-{Linear번호}] 제목`** 형식입니다. conventional commit prefix는 커밋에만 쓰고 PR 제목에는 붙이지 않습니다.
  - 예: `[APP-51] 실시간 전사 종료 안정화 및 서버 진단 로그 개선`
- PR 본문은 **`.github/pull_request_template.md`** 구조(Related Issue / Summary / Verification / Impact / Checklist / Notes)를 따릅니다.
  - Related Issue에 Linear 이슈 링크를 적습니다.
  - Verification에는 실제 실행한 검증만 체크하고, 핵심 동작별로 어떤 테스트가 보장하는지 적습니다.
  - Notes에는 확인한 사실과 추정을 구분하고, 리뷰어가 판단할 설계 선택·알려진 갭을 적습니다.
- 계약이 바뀌면 docs repo(`team-minswon/docs`) 미러 갱신을 같은 PR 흐름에 포함합니다. REST는 `./gradlew openapi3` 산출물을 `contracts/openapi3-server.yml`로, WebSocket은 루트 `asyncapi.yml`을 `contracts/asyncapi-web-server.yml`의 전사 STOMP 구간으로 복사합니다(같은 파일의 agent 채팅 SSE 구간은 docs가 원본이라 덮어쓰지 않습니다).

---

## 4. 코드 리뷰 지침 (Code Review Guidelines)

1. 코드 리뷰 피드백 및 설명은 반드시 한국어로 명확하고 친절하게 작성하세요.
2. 코드 변경 사항이 복잡하거나 흐름 파악이 어려운 경우, 사용자가 직관적으로 이해할 수 있도록 Mermaid 차트(플로우차트, 시퀀스 다이어그램 등)를 활용해 시각화해 주세요.
3. 코드 내 보안 취약점, 메모리 누수, 예외 처리 누락 등을 최우선으로 검토하고 개선안을 제시해 주세요.
4. 단순 가독성 개선 및 권장 사항과 반드시 수정이 필요한 중요 이슈(보안/오류)를 구분해서 피드백해 주세요.
