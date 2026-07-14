# Swagger 제거 설계

## 목표

Heymoa Server에서 Swagger/OpenAPI 문서 생성 기능과 관련 코드를 완전히 제거한다. 일반 REST API의 요청·응답 형식, `AppResponse` 래핑, 인증·인가 동작은 변경하지 않는다.

## 범위

- Gradle의 springdoc 버전 변수와 `springdoc-openapi-starter-webmvc-ui` 의존성을 제거한다.
- `OpenApiConfig`를 삭제한다.
- Controller와 presentation DTO 및 공통 응답 객체에서 `io.swagger.v3.oas.annotations.*` import와 어노테이션을 모두 제거한다.
- local/prod 설정의 `springdoc` 항목을 제거한다.
- Spring Security에서 `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`에 부여한 `permitAll` 규칙을 제거한다.
- Swagger/OpenAPI 전용 테스트가 존재하면 제거한다.
- `AGENTS.md`의 OpenAPI/Swagger 도구·어노테이션·설정 규칙을 제거하고, Swagger와 무관한 API DTO 계층 및 명명 규칙만 유지한다.

과거 의사결정 기록인 `docs/superpowers/**`의 기존 설계·계획 문서는 이력 보존을 위해 수정하지 않는다.

## 접근 방법

검토한 선택지는 세 가지다.

1. 설정으로 Swagger UI만 비활성화: 코드와 의존성이 남으므로 요청을 충족하지 않는다.
2. springdoc 의존성·설정만 제거: 어노테이션이 컴파일되지 않으며, 관련 코드도 남는다.
3. 완전 제거: 의존성, 설정, 구성 클래스, 어노테이션, Security 예외, 관련 테스트와 개발 규칙을 함께 정리한다.

요청에 맞춰 3번을 적용한다.

## 동작 보존

- 모든 Controller의 매핑, 파라미터, 상태 코드와 반환 타입은 유지한다.
- `AppResponse`, `AppErrorBody`, `AppErrorDetail`의 필드와 직렬화 형태는 유지한다.
- OAuth2 로그인, 토큰 갱신·로그아웃, cookie bearer 인증 등 Spring Security 기능은 유지한다.
- 제거 후 `/swagger-ui*`와 `/v3/api-docs/**`는 더 이상 제공되지 않는다.

## 검증

- 실행 코드, 테스트, Gradle 및 애플리케이션 설정, `AGENTS.md`에서 `springdoc`, `io.swagger`, Swagger UI, API docs 관련 활성 참조가 사라졌는지 검색한다. 과거 `docs/superpowers/**` 기록은 검색 대상에서 제외한다.
- Kotlin 컴파일과 포맷 검사를 수행한다.
- 전체 자동화 테스트를 실행해 기존 REST API와 Security 동작에 회귀가 없는지 확인한다.

