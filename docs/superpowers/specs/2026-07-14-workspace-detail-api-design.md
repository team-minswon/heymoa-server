# 워크스페이스 상세 조회 API 설계

## 목표

인증 사용자가 자신이 참여 중인 워크스페이스의 기본 정보와 현재 사용자의 역할 및 기본 워크스페이스 여부를 조회할 수 있는 상세 API를 제공한다. 조회 조건에 사용자 멤버십을 포함해 비멤버에게 워크스페이스 존재 여부와 데이터가 노출되지 않도록 한다.

## 범위

- `GET /v1/workspaces/{workspaceId}` API 추가
- 워크스페이스, 현재 사용자 멤버십, 기본 워크스페이스 여부를 결합하는 Querydsl 상세 조회 추가
- 기존 `GetWorkspaceService`를 인증 사용자 기준 상세 조회 유스케이스로 변경
- 기존 목록 Projection과 presentation 응답 DTO 재사용
- 단위, Query DAO 통합, E2E 테스트 추가
- OpenAPI 문서화 추가

다음 항목은 이번 범위에 포함하지 않는다.

- 워크스페이스의 프로젝트 수 또는 멤버 수 반환
- 워크스페이스 멤버 목록 반환
- `createdAt`, `updatedAt` 반환
- TSID 문자 집합을 검사하는 커스텀 검증기 추가
- 워크스페이스 정보나 멤버십 상태 변경
- 목록 API의 계약 또는 정렬 정책 변경

## 확정된 제품 규칙

- 인증 사용자는 자신이 멤버인 워크스페이스만 상세 조회할 수 있다.
- 상세 응답은 기존 목록 항목과 같은 다섯 필드인 `workspaceId`, `name`, `description`, `role`, `isDefault`를 반환한다.
- 비멤버와 존재하지 않는 워크스페이스는 모두 `404 WORKSPACE_NOT_FOUND`로 처리한다.
- path의 `workspaceId`가 13자가 아니면 `400 BAD_REQUEST`로 처리한다.
- 길이가 13자인 문자열은 별도의 TSID 문자 집합 검사 없이 조회한다. 조회되는 행이 없으면 `404 WORKSPACE_NOT_FOUND`로 처리한다.
- 조회 API에서는 ADMIN과 MEMBER 모두 같은 상세 정보를 조회할 수 있으며 `403` 응답을 사용하지 않는다.

## 검토한 접근법

### 선택: 사용자와 워크스페이스를 함께 조건으로 하는 단일 Query DAO 조회

`WorkspaceQueryDao`에 사용자 ID와 워크스페이스 ID를 함께 받는 상세 조회를 추가한다. 구현체는 WorkspaceMember를 기준으로 Workspace와 User를 조인하고 두 ID가 모두 일치하는 경우에만 `WorkspaceSummaryProjection`을 반환한다. `GetWorkspaceService`는 결과가 없으면 `WorkspaceNotFoundException`을 발생시킨다.

이 방식은 조회에 필요한 이름, 설명, 역할, 기본 여부를 한 번의 side effect 없는 Querydsl 쿼리로 가져온다. 멤버가 아닌 사용자의 Workspace가 application 계층으로 전달되지 않으며, 화면 상세 조합 조회를 Query DAO로 분리한다는 프로젝트 규칙에도 부합한다.

### 제외: WorkspaceAccessHandler 확인 후 Query DAO 조회

`WorkspaceAccessHandler.requireMember`로 멤버십을 먼저 확인한 후 상세 정보를 별도로 조회할 수 있다. 접근 의도는 명시적이지만 멤버십 확인과 상세 조합을 위해 두 번 조회하게 된다. 단일 상세 조회 조건으로 동일한 보안 정책을 보장할 수 있으므로 추가 조회를 선택하지 않는다.

### 제외: 여러 Repository 조회 후 Service에서 결과 조립

Workspace, WorkspaceMember, User를 각각 Repository로 조회해 결과를 구성할 수 있다. 그러나 쿼리 수가 늘고 상세 조합 조회를 Query DAO에 두라는 규칙에 어긋나므로 선택하지 않는다.

## 아키텍처와 구성 요소

### Presentation

`WorkspaceController`에 `GET /v1/workspaces/{workspaceId}` endpoint를 추가하고 기존 `GetWorkspaceService`를 주입한다.

Controller는 다음 책임만 가진다.

- Spring Security가 제공한 `UserPrincipal.userId`와 path의 `workspaceId`를 Service에 전달한다.
- `workspaceId`에 `@Size(min = 13, max = 13)`을 적용한다.
- application Projection을 `WorkspaceResponse.from(...)`으로 변환한다.
- `AppResponse.success(...)`로 감싼 `200 OK`를 반환한다.
- OpenAPI에 `200`, `400`, `401`, `404` 응답을 문서화한다.

상세와 목록의 외부 계약이 같으므로 별도 `WorkspaceDetailResponse`를 만들지 않고 기존 `WorkspaceResponse`를 재사용한다. 기존 Schema 설명인 “워크스페이스 목록 항목”은 두 API에 모두 맞도록 “워크스페이스 정보”로 변경한다.

### Application

`GetWorkspaceService`의 입력을 `(userId: String, workspaceId: String)`으로 변경하고 반환 타입을 `WorkspaceSummaryProjection`으로 변경한다. Service는 `@Transactional(readOnly = true)` 경계 안에서 `WorkspaceQueryDao`만 호출한다.

조회 결과가 `null`이면 `WorkspaceNotFoundException`을 발생시킨다. 다른 Service를 호출하거나 상태를 변경하지 않는다. 현재 `GetWorkspaceService`는 다른 코드에서 사용되지 않으므로 기존 호출부 호환을 위한 별도 overload는 만들지 않는다.

`WorkspaceQueryDao`에는 다음 계약을 추가한다.

```kotlin
fun findByWorkspaceIdAndUserId(
    workspaceId: String,
    userId: String,
): WorkspaceSummaryProjection?
```

목록과 상세의 반환 필드가 같으므로 기존 `WorkspaceSummaryProjection`을 재사용한다.

### Infra

`WorkspaceQueryDaoImpl`은 WorkspaceMember를 기준으로 Workspace와 User를 inner join한다. 조회 조건은 `workspace.id = workspaceId`와 `workspaceMember.userId = userId`를 모두 포함한다.

Projection은 다음 값을 반환한다.

- Workspace ID
- Workspace 이름
- Workspace 설명
- 현재 WorkspaceMember의 역할
- `workspace.id = user.defaultWorkspaceId` 비교 결과

DB의 `(workspace_id, user_id)` 유니크 제약으로 상세 조회 결과는 최대 한 행이다. WorkspaceMember의 Workspace 및 User 외래 키로 조인 대상의 참조 무결성이 보장된다.

## API 계약

### 요청

```http
GET /v1/workspaces/0HZX2K7M9Q4AB
Cookie: access_token=...
```

- 인증이 필요하다.
- `workspaceId`는 정확히 13자인 문자열이어야 한다.
- 이번 범위에서는 길이 외의 TSID 문자 집합을 검증하지 않는다.

### 성공 응답

`200 OK`

```json
{
  "data": {
    "workspaceId": "0HZX2K7M9Q4AB",
    "name": "제품팀",
    "description": "회의 기록",
    "role": "MEMBER",
    "isDefault": false
  }
}
```

`description`은 값이 없으면 `null`이다. `role`은 현재 인증 사용자의 역할이며 `ADMIN` 또는 `MEMBER`다. `isDefault`는 조회 대상이 현재 사용자의 기본 워크스페이스인지 나타낸다.

## 데이터 흐름

1. Spring Security가 access token cookie를 검증하고 `UserPrincipal`을 제공한다.
2. Spring MVC가 `workspaceId` 길이를 검증한다.
3. Controller가 `userId`와 `workspaceId`로 `GetWorkspaceService`를 호출한다.
4. Service가 `WorkspaceQueryDao.findByWorkspaceIdAndUserId`를 호출한다.
5. Query DAO가 WorkspaceMember, Workspace, User를 조인해 사용자 멤버십이 있는 대상만 조회한다.
6. 결과가 있으면 Service가 `WorkspaceSummaryProjection`을 반환한다.
7. Controller가 Projection을 `WorkspaceResponse`로 변환해 `200 OK`를 반환한다.

권한 확인과 상세 데이터 조회가 같은 쿼리에서 수행되므로 두 조회 사이의 멤버십 변경이나 데이터 누수 가능성을 만들지 않는다.

## 오류 처리

- 인증 정보 없음: `401 UNAUTHORIZED`
- `workspaceId` 길이가 13자가 아님: `400 BAD_REQUEST`
- 길이는 유효하지만 Workspace가 존재하지 않음: `404 WORKSPACE_NOT_FOUND`
- Workspace는 존재하지만 현재 사용자가 비멤버임: `404 WORKSPACE_NOT_FOUND`
- 예상하지 못한 DB 또는 서버 오류: `500 INTERNAL_SERVER_ERROR`

13자리 path 검증 실패는 기존 `GlobalExceptionHandler`의 `HandlerMethodValidationException` 처리로 `BAD_REQUEST` 응답이 된다. DAO는 미존재와 비멤버 모두 `null`을 반환하며 Service가 동일한 `WorkspaceNotFoundException`으로 변환한다. 따라서 외부 응답만으로 Workspace 존재 여부를 구분할 수 없다.

## 테스트 설계

모든 테스트 메서드와 Kotest 스펙 이름은 한글로 작성한다.

### 단위 테스트

`GetWorkspaceServiceTest`를 Kotest `DescribeSpec`과 MockK로 작성한다.

- Service가 사용자 ID와 워크스페이스 ID를 DAO에 전달하고 반환된 Projection을 반환하는지 검증한다.
- DAO 결과가 `null`이면 `WorkspaceNotFoundException`이 발생하는지 검증한다.

### Query DAO 통합 테스트

기존 `WorkspaceQueryDaoIT`에 상세 조회 시나리오를 추가한다. JUnit 5, `AbstractIntegrationTest`, AssertJ를 사용한다.

- 멤버가 자신의 Workspace를 조회하면 이름, 설명, 역할, 기본 여부가 정확히 반환되는지 검증한다.
- 비멤버가 Workspace ID를 알고 있어도 상세 조회 결과가 `null`인지 검증한다.
- 다른 Workspace 또는 다른 사용자의 역할과 기본 여부가 결과에 섞이지 않는지 검증한다.

### E2E 테스트

기존 `WorkspaceControllerE2eTest`에 다음 시나리오를 추가한다. 테스트는 실제 Security filter chain, Controller, Service, Querydsl/JPA와 Testcontainers PostgreSQL을 통과한다.

- 멤버의 상세 조회는 `200`과 확정된 다섯 필드를 반환한다.
- 비멤버의 상세 조회는 `404 WORKSPACE_NOT_FOUND`를 반환한다.
- 존재하지 않는 13자리 ID는 `404 WORKSPACE_NOT_FOUND`를 반환한다.
- 13자리가 아닌 ID는 `400 BAD_REQUEST`를 반환한다.
- 인증 cookie가 없으면 `401 UNAUTHORIZED`를 반환한다.

상태 변경, 락, 멱등성 분기가 없는 읽기 전용 기능이므로 동시성 테스트는 추가하지 않는다. 전체 테스트와 정적 검사를 실행해 기존 Workspace 생성, 목록, 기본값 변경, 수정 흐름의 회귀도 확인한다.

## 성공 기준

- 인증된 멤버가 `GET /v1/workspaces/{workspaceId}`로 Workspace 상세 정보를 조회한다.
- 응답은 13자리 Workspace ID 문자열과 이름, 설명, 현재 역할, 기본 여부만 포함한다.
- 비멤버와 존재하지 않는 Workspace는 외부에서 구분할 수 없다.
- 잘못된 Workspace ID 길이는 조회 전에 `400 BAD_REQUEST`로 거부된다.
- 상세 조합은 side effect 없는 단일 Querydsl 쿼리로 수행된다.
- application/domain 타입을 API 응답으로 직접 노출하지 않는다.
- 기존 Workspace API가 회귀 없이 동작한다.
