# Workspace 엔티티 캡슐화 설계

## 목적

`Workspace`의 생성과 상태 변경이 도메인 메서드를 통해서만 이루어지도록 캡슐화한다. 아울러 통합/E2E 테스트 이름이 테스트 대상을 명확히 드러내도록 프로젝트 규칙을 구체화한다.

## Workspace 생성과 영속 상태

- `Workspace`의 주 생성자는 `private`으로 선언한다.
- 주 생성자는 이름과 설명을 일반 매개변수로 전달받고, 영속 프로퍼티 초기화 시점에 항상 정규화한다.
- 이름과 설명은 클래스 본문에 선언한 JPA 영속 프로퍼티로 보관하고 setter는 `private`으로 제한한다.
- JPA all-open 플러그인이 엔티티 프로퍼티를 open으로 변환하지 않도록 두 프로퍼티를 `final var`로 명시한다.
- 일반 워크스페이스는 `Workspace.create(name, description)` 정적 팩토리 메서드로 생성한다.
- 일반 팩토리 메서드는 입력값을 private 생성자에 전달하며 생성자 경계의 영속 프로퍼티 초기화가 정규화를 강제한다.
- 이름과 설명 변경은 `update(name, description)`을 통해서만 수행하며, 생성과 동일한 정규화 규칙을 적용한다.
- 최초 가입용 `createDefault(userName)` 팩토리는 기본 이름 계산과 엔티티 생성을 함께 담당한다.
- 기본 이름 계산 함수는 companion 내부 구현으로 제한한다.

이 구조는 `persistedName` 같은 별도 영속 필드와 위임 getter 없이 도메인 이름을 그대로 사용한다. `private set`으로 외부 직접 변경은 차단하면서 Hibernate와 Querydsl도 `name`, `description` 프로퍼티를 그대로 사용한다.

## 호출부 변경

- 프로덕션과 테스트의 모든 `Workspace(...)` 직접 호출을 `Workspace.create(...)`로 변경한다.
- 조회, 갱신 서비스와 API 응답 계약은 변경하지 않는다.
- Querydsl 조회 구현은 `workspace.name`, `workspace.description` 경로를 사용한다.

## 테스트 명명 규칙

- 통합 테스트는 테스트 대상 클래스의 기존 이름에 `IT`를 붙인다.
  - `OAuth2LoginService` → `OAuth2LoginServiceIT`
  - `AccountRepository` → `AccountRepositoryIT`
  - `WorkspaceQueryDao` → `WorkspaceQueryDaoIT`
- E2E 테스트는 테스트 대상 클래스의 기존 이름에 `E2eTest`를 붙인다.
  - `WorkspaceController` → `WorkspaceControllerE2eTest`
- `IntegrationTest` 접미사와 대상 이름을 생략한 축약형은 사용하지 않는다.
- 기존 `OAuth2LoginIT`는 `OAuth2LoginServiceIT`로 변경한다.

## 테스트 전략

- 도메인 테스트는 `Workspace.create(...)`가 이름과 설명을 정규화하고 잘못된 값을 거부하는지 검증한다.
- 도메인 테스트는 `Workspace.createDefault(...)`가 100자 이하 기본 이름과 null 설명을 생성하는지 검증한다.
- `update(...)` 이후에도 private setter를 우회하지 않고 동일한 불변식이 유지되는지 검증한다.
- 컴파일 및 전체 테스트를 통해 JPA 저장/조회, Querydsl 조회, OAuth 최초 가입, Workspace API 흐름의 회귀가 없는지 확인한다.

## 범위 제외

- 다른 기존 엔티티의 생성 패턴 일괄 변경
- API 계약 또는 데이터베이스 스키마 변경
- 새로운 워크스페이스 유스케이스 추가
