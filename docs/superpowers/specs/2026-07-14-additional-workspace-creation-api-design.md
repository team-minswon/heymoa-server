# 추가 워크스페이스 생성 API 설계

## 목표

인증 사용자가 기존 기본 워크스페이스를 유지한 채 새 워크스페이스를 추가 생성할 수 있는 API를 제공한다. 생성된 워크스페이스와 생성자의 `ADMIN` 멤버십은 하나의 트랜잭션에서 저장하며, 성공 응답에는 생성된 워크스페이스의 전체 정보를 반환한다.

## 범위

- `POST /v1/workspaces` API 추가
- Workspace와 생성자의 `ADMIN` WorkspaceMember 생성
- 생성 요청·응답 DTO와 application Command·Result 추가
- 단위, 통합, E2E 테스트 추가
- OpenAPI 문서화 추가

다음 항목은 이번 범위에 포함하지 않는다.

- 새 워크스페이스를 기본 워크스페이스로 자동 지정
- Workspace 생성 개수 제한
- 같은 이름의 Workspace 중복 방지
- 멱등성 키 지원
- 기본 Project 또는 Folder 자동 생성
- 멤버 초대와 역할 관리
- Workspace 삭제
- 도메인 엔티티 또는 DB 스키마 변경

## 제품 규칙

- 모든 인증 사용자는 추가 Workspace를 생성할 수 있다.
- 사용자별 생성 개수 제한은 두지 않는다.
- 생성자는 새 Workspace의 `ADMIN` 멤버가 된다.
- 추가 생성 후에도 `User.defaultWorkspaceId`는 변경하지 않는다.
- Workspace 이름은 중복될 수 있다. 동일한 요청을 반복하면 매번 서로 다른 TSID를 가진 Workspace를 생성한다.
- 생성 시 Workspace와 생성자의 멤버십만 만들며 다른 리소스는 자동 생성하지 않는다.

## 검토한 접근법

### 선택: CreateWorkspaceService에서 두 Repository 조율

`CreateWorkspaceService`가 `WorkspaceRepository`와 `WorkspaceMemberRepository`에 직접 의존해 Workspace와 `ADMIN` 멤버십을 순서대로 저장한다.

이 방식은 하나의 생성 유스케이스만 담당하는 Service를 유지하고, Service 간 직접 호출을 만들지 않는다. Google 신규 사용자 가입의 `ProvisionGoogleUserHandler`와 일부 저장 단계가 유사하지만, 가입 흐름은 Workspace, User, Member를 순서대로 구성하므로 책임과 입력이 다르다. 공통화를 위한 기존 인증 흐름 변경은 이번 범위에 비해 비용이 크므로 중복되는 소수의 조율 코드를 허용한다.

### 제외: 공통 WorkspaceProvisionHandler 추출

신규 API와 Google 가입 프로비저닝에서 재사용할 Handler를 만들 수 있지만, 기존 사용자에게 Workspace를 추가하는 흐름과 User를 새로 만드는 가입 흐름의 입력과 저장 순서가 다르다. 공통 인터페이스가 어색해지고 인증 흐름까지 변경해야 하므로 적용하지 않는다.

### 제외: Workspace와 WorkspaceMember의 JPA 연관관계 및 cascade 저장

객체 한 번의 저장으로 처리할 수 있지만, 현재 프로젝트의 TSID 문자열 참조 방식과 충돌한다. 이번 API를 위해 엔티티 관계와 저장 구조를 변경하지 않는다.

## 아키텍처와 구성 요소

### Presentation

`WorkspaceController`에 `POST /v1/workspaces` endpoint를 추가한다. Controller는 인증된 `UserPrincipal.userId`와 요청을 `CreateWorkspaceCommand`로 변환해 Service를 호출한다. application 결과는 Controller에서 `CreateWorkspaceResponse`로 변환하며 domain 객체나 application Result를 외부에 직접 노출하지 않는다.

`CreateWorkspaceRequest`는 다음 필드를 가진다.

- `name: String`: 필수 Workspace 이름
- `description: String? = null`: 생략 가능한 설명

`CreateWorkspaceResponse`는 다음 필드를 가진다.

- `workspaceId: String`: 13자리 Workspace TSID
- `name: String`: 정규화된 이름
- `description: String?`: 정규화된 설명
- `role: String`: 생성자의 역할인 `ADMIN`
- `isDefault: Boolean`: 항상 `false`

Swagger 어노테이션은 Controller와 presentation DTO에만 둔다.

### Application

다음 타입을 추가한다.

- `CreateWorkspaceCommand`: 사용자 ID, 이름, 설명 전달
- `CreateWorkspaceResult`: Workspace ID, 정규화된 이름과 설명, 생성자의 역할, 기본 Workspace 여부 전달
- `CreateWorkspaceService`: 추가 Workspace 생성 유스케이스 수행

`CreateWorkspaceService`는 다른 Service를 호출하지 않고 `WorkspaceRepository`와 `WorkspaceMemberRepository`에 직접 의존한다. 여러 유스케이스가 공유할 신규 로직이 없으므로 Handler를 추가하지 않는다.

### Domain과 Infra

Workspace는 기존 `Workspace.create(name, description)` 정적 팩토리를 사용한다. 멤버십은 기존 `WorkspaceMember`와 `WorkspaceMemberRole.ADMIN`을 사용한다. 기존 Repository 계약과 구현으로 저장할 수 있으므로 domain, repository, migration은 변경하지 않는다.

## API 계약

### 요청

`POST /v1/workspaces`

```json
{
  "name": "제품팀",
  "description": "제품 회의와 인터뷰 기록"
}
```

- `name`은 필수다.
- `description`은 생략하거나 `null`로 전달할 수 있다.
- 이름은 앞뒤 공백을 제거한 뒤 1~100자여야 한다.
- 설명은 앞뒤 공백을 제거한 뒤 최대 1,000자여야 한다.
- 설명을 생략하거나 `null` 또는 공백만 전달하면 `null`로 저장한다.
- presentation 요청 검증은 공백 이름을 조기에 거부하고, 최종 길이와 정규화 검증은 기존 Workspace 도메인 규칙으로 보장한다. 따라서 앞뒤 공백을 제거한 결과가 길이 제한 이내라면 허용한다.

### 성공 응답

`201 Created`

```json
{
  "data": {
    "workspaceId": "0HZX2K7M9Q4AB",
    "name": "제품팀",
    "description": "제품 회의와 인터뷰 기록",
    "role": "ADMIN",
    "isDefault": false
  }
}
```

새 Workspace를 조회하는 별도 상세 endpoint가 없으므로 `Location` 헤더는 추가하지 않는다.

## 데이터 흐름과 트랜잭션

1. Spring Security가 인증 사용자를 `UserPrincipal`로 제공한다.
2. Controller가 요청과 사용자 ID를 `CreateWorkspaceCommand`로 변환한다.
3. `CreateWorkspaceService`가 `Workspace.create(name, description)`으로 Workspace를 구성한다.
4. `WorkspaceRepository.save`로 Workspace를 저장하고 생성된 TSID를 확보한다.
5. Workspace ID, 사용자 ID, `ADMIN` 역할로 WorkspaceMember를 구성한다.
6. `WorkspaceMemberRepository.save`로 멤버십을 저장한다.
7. Service가 저장 결과를 `CreateWorkspaceResult`로 반환한다.
8. Controller가 `CreateWorkspaceResponse`로 변환해 `201 Created`를 반환한다.

Service 전체를 `@Transactional`로 묶는다. Workspace 저장 후 멤버십 저장이 실패하면 Workspace 저장도 롤백한다. Service는 User를 조회하거나 수정하지 않으므로 기존 `defaultWorkspaceId`는 유지된다. 신규 TSID는 기존 기본 Workspace ID와 같을 수 없으므로 생성 결과의 `isDefault`는 `false`다.

## 오류 처리

- 요청 본문 형식 오류, 공백 이름, 길이 제한 위반: `400 Bad Request`, `BAD_REQUEST`
- 인증 정보 없음: `401 Unauthorized`, `UNAUTHORIZED`
- 예상하지 못한 DB 저장 또는 트랜잭션 실패: `500 Internal Server Error`, `INTERNAL_SERVER_ERROR`

Workspace 이름 중복은 허용하므로 `409 Conflict`를 반환하지 않는다. 신규 Workspace TSID를 사용하므로 정상 요청에서 `(workspace_id, user_id)` 멤버십 유니크 제약과 충돌하지 않는다. 인증 주체의 User가 DB에 존재한다는 것은 기존 인증 흐름의 전제로 두며, 이를 확인하기 위한 User 조회는 추가하지 않는다.

## 테스트 설계

모든 테스트 메서드와 Kotest 스펙 이름은 한글로 작성한다.

### 단위 테스트

`CreateWorkspaceServiceTest`를 Kotest `DescribeSpec`과 MockK로 작성한다.

- Workspace를 저장하고 생성된 ID를 사용하는지 확인한다.
- 인증 사용자를 새 Workspace의 `ADMIN` 멤버로 저장하는지 확인한다.
- 결과에 정규화된 이름과 설명, `ADMIN`, `isDefault=false`가 포함되는지 확인한다.

기존 `WorkspaceTest`가 이름과 설명의 불변식과 정규화를 이미 검증하므로 같은 도메인 테스트를 중복 추가하지 않는다.

### 통합 테스트

`CreateWorkspaceServiceIT`가 `AbstractIntegrationTest`를 확장한다. 실제 Workspace Repository와 PostgreSQL을 사용하되 `WorkspaceMemberRepository`를 `SpykBean`으로 감싸 저장 실패를 발생시킨다. Service 호출이 실패한 뒤 Workspace 행이 남지 않았는지 확인해 트랜잭션 롤백을 검증한다.

### E2E 테스트

기존 `WorkspaceControllerE2eTest`에 다음 시나리오를 추가한다. 테스트는 실제 Spring Boot HTTP 서버, Security filter chain, Controller, Service, JPA와 Testcontainers PostgreSQL을 통과한다. OAuth 공급자는 호출하지 않고 기존 테스트 방식대로 실제 TokenProvider가 발급한 액세스 토큰 쿠키를 사용한다.

- 인증 사용자가 Workspace를 생성하면 `201`과 전체 생성 정보를 반환한다.
- DB에 Workspace와 생성자의 `ADMIN` 멤버십이 저장된다.
- 생성 후에도 기존 `defaultWorkspaceId`가 유지된다.
- 설명 생략과 공백 설명은 `null`로 응답하고 저장한다.
- 동일한 이름으로 두 번 생성하면 서로 다른 13자리 TSID와 두 멤버십이 생성된다.
- 잘못된 이름 또는 설명은 `400`이며 Workspace와 멤버십이 추가되지 않는다.
- 인증 쿠키가 없으면 `401`이며 데이터가 추가되지 않는다.

DTO 검증 단계의 실패는 Service에 진입하지 않으므로 E2E 테스트에서는 쓰기 미발생을 확인한다. Workspace 저장 후 멤버십 실패의 실제 롤백은 통합 테스트가 담당한다.

별도의 Repository 또는 QueryDao 테스트는 추가하지 않는다. 스키마와 조회 로직이 바뀌지 않기 때문이다. 생성 개수 제한, 멱등성, 동일 행 갱신이 없으므로 이번 범위에 동시성 제어 테스트를 추가하지 않는다.

## 성공 기준

- 인증 사용자가 유효한 요청으로 Workspace를 추가 생성하고 `201` 응답을 받는다.
- 생성자는 새 Workspace의 `ADMIN` 멤버다.
- 기존 기본 Workspace는 바뀌지 않는다.
- Workspace와 멤버십은 원자적으로 저장된다.
- 이름 중복과 반복 생성이 허용된다.
- API 응답은 13자리 TSID 문자열과 정규화된 데이터를 반환한다.
- 기존 Workspace 조회·기본값 변경·수정 기능은 회귀 없이 동작한다.
