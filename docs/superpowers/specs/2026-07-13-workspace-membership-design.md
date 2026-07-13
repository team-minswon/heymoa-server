# 워크스페이스와 멤버십 설계

## 목표

Google 신규 로그인 사용자를 위한 개인 워크스페이스와 ADMIN 멤버십을 원자적으로 생성한다. 인증된 사용자는 자신이 참여한 워크스페이스 목록을 조회하고, 기본 워크스페이스를 변경하며, ADMIN 권한이 있는 워크스페이스의 이름과 설명을 변경할 수 있다.

이번 범위에는 멤버 초대, 역할 변경, 멤버 내보내기, 워크스페이스 생성·삭제 API를 포함하지 않는다. 서비스가 운영되기 전이므로 기존 사용자 데이터 이전이나 하위 호환도 다루지 않는다.

## 제품 규칙

- 사용자는 여러 워크스페이스에 참여할 수 있다.
- Google 신규 로그인 사용자는 개인 워크스페이스 하나를 가진 상태로 가입을 완료한다.
- 개인 워크스페이스의 초기 이름은 `"{Google 표시 이름}'s 워크스페이스"`이다.
- 초기 설명은 `null`이다.
- 최초 사용자의 역할은 `ADMIN`이다.
- 역할은 `ADMIN`, `MEMBER`만 지원한다.
- `ADMIN`만 워크스페이스 정보를 변경할 수 있다.
- 모든 멤버는 자신이 참여한 워크스페이스를 기본 워크스페이스로 지정할 수 있다.
- 워크스페이스 이름은 중복될 수 있으며 TSID로 식별한다.
- 멤버 관리 기능은 후속 범위로 둔다.

## 데이터 모델

### Workspace

`Workspace`는 `AuditableEntity`를 상속하고 다음 필드를 가진다.

- `id: String?`: Hypersistence Utils `@Tsid`로 생성하는 13자리 공개 식별자
- `name: String`: 앞뒤 공백을 제거한 1~100자 이름
- `description: String?`: 최대 1,000자 설명
- `createdAt`, `updatedAt`: 공통 감사 필드

빈 문자열이나 공백만 있는 설명은 `null`로 정규화한다. 이름은 전역 또는 사용자 범위의 유니크 제약을 두지 않는다. Google 표시 이름으로 초기 이름을 만들 때 전체 이름이 100자를 넘으면 표시 이름 부분을 잘라 접미사를 포함한 결과를 100자 이내로 만든다.

### WorkspaceMember

`WorkspaceMember`는 `AuditableEntity`를 상속하고 다음 필드를 가진다.

- `id: String?`: 13자리 TSID
- `workspaceId: String`: Workspace TSID
- `userId: String`: User TSID
- `role: WorkspaceMemberRole`: `ADMIN` 또는 `MEMBER`
- `createdAt`, `updatedAt`: 공통 감사 필드

JPA 객체 연관관계 대신 TSID 문자열을 저장한다. DB는 `workspace_id`와 `user_id` 외래 키를 두고, `(workspace_id, user_id)` 유니크 제약으로 동일 사용자의 중복 멤버십을 방지한다. 역할 컬럼에는 `ADMIN`, `MEMBER`만 허용하는 체크 제약을 둔다.

### User

`User`에 `defaultWorkspaceId: String`을 추가한다. 이 필드는 13자리 TSID 문자열이며 `workspaces.id`를 참조한다. 가입을 완료한 사용자는 항상 기본 워크스페이스를 가지므로 `NOT NULL`로 저장한다.

기본 워크스페이스가 사용자의 실제 멤버십인지는 애플리케이션 계층에서 검증한다. JPA 객체 연관관계는 선언하지 않는다.

## 스키마

운영 전 프로젝트이므로 `V1__init.sql`을 현재 최종 모델에 맞게 재작성하고 기존 `V2__domain_scaffolding.sql`의 테이블 정의를 V1으로 합친다. 최소한 다음 제약을 포함한다.

- `workspaces.id`: `VARCHAR(13)` 기본 키
- `workspaces.name`: `VARCHAR(100) NOT NULL`
- `workspaces.description`: `VARCHAR(1000) NULL`
- `users.default_workspace_id`: `VARCHAR(13) NOT NULL`, Workspace 외래 키
- `workspace_members.id`: `VARCHAR(13)` 기본 키
- `workspace_members.workspace_id`: `VARCHAR(13) NOT NULL`, Workspace 외래 키
- `workspace_members.user_id`: `VARCHAR(13) NOT NULL`, User 외래 키
- `workspace_members.role`: `VARCHAR(20) NOT NULL`, 역할 체크 제약
- `(workspace_members.workspace_id, workspace_members.user_id)`: 유니크 제약
- Workspace와 WorkspaceMember의 감사 시각 컬럼

Workspace는 User에 의존하지 않으므로 신규 가입 트랜잭션에서 Workspace를 먼저 생성한 뒤 해당 ID를 가진 User를 생성할 수 있다.

## 애플리케이션 구조

### ProvisionGoogleUserHandler

`OAuth2LoginService`가 신규 Google 계정을 감지했을 때 호출하는 application Handler다. 다음 작업을 조율한다.

1. Google 표시 이름으로 Workspace를 생성한다.
2. Workspace ID를 `defaultWorkspaceId`로 가진 User를 생성한다.
3. Workspace와 User를 연결하는 `ADMIN` WorkspaceMember를 생성한다.
4. 저장된 User를 반환한다.

Handler는 UserRepository, WorkspaceRepository, WorkspaceMemberRepository에 직접 의존한다. `OAuth2LoginService`의 기존 트랜잭션 안에서 실행되며 이후 Account 또는 Session 저장까지 어느 단계에서든 실패하면 User, Workspace, WorkspaceMember도 함께 롤백된다.

기존 계정으로 로그인할 때는 Handler를 호출하지 않고 기존 User를 조회한다.

### GetWorkspacesService

인증 사용자 ID를 받아 `WorkspaceQueryDao`를 통해 참여 워크스페이스 목록을 조회한다. Query DAO는 Querydsl과 `@QueryProjection` Q DTO를 사용하여 Workspace, WorkspaceMember, User를 조합한다. 상태 변경이나 외부 호출은 하지 않는다.

결과는 기본 워크스페이스를 먼저 배치하고 나머지를 Workspace 생성 시각 오름차순으로 정렬한다.

### ChangeDefaultWorkspaceService

사용자 ID와 대상 Workspace ID를 받아 다음을 수행한다.

1. 대상 Workspace가 사용자의 멤버십인지 확인한다.
2. 멤버십이 없으면 Workspace 존재 여부와 관계없이 찾을 수 없음으로 처리한다.
3. 이미 기본 Workspace라면 변경 없이 성공한다.
4. 그렇지 않으면 `User.defaultWorkspaceId`를 변경하고 저장한다.

`ADMIN`, `MEMBER` 모두 사용할 수 있다. User 한 행만 갱신하므로 별도 비관적 락을 사용하지 않으며 동시 요청에서는 마지막으로 커밋된 값이 남는다.

### UpdateWorkspaceService

사용자 ID, Workspace ID, 새 이름과 설명을 받아 다음을 수행한다.

1. 사용자의 WorkspaceMember를 조회한다.
2. 멤버십이 없으면 찾을 수 없음으로 처리한다.
3. 역할이 `ADMIN`이 아니면 권한 없음으로 처리한다.
4. Workspace 도메인 메서드로 이름과 설명을 변경하고 저장한다.

Service 간 직접 호출은 하지 않는다. 각 쓰기 Service는 필요한 Repository 또는 재사용 Handler에만 의존한다.

## API 계약

모든 API는 인증이 필요하며 공개 식별자를 13자리 TSID 문자열로 주고받는다. application projection이나 domain 객체를 직접 노출하지 않고 Controller에서 presentation Response DTO로 변환한다. OpenAPI 문서와 Swagger UI는 프로젝트 표준인 `org.springdoc:springdoc-openapi-starter-webmvc-ui`를 사용하고, OpenAPI 어노테이션은 presentation 계층의 Controller와 API 요청·응답 DTO에만 둔다.

### 워크스페이스 목록

`GET /v1/workspaces`

별도 페이지네이션 없이 인증 사용자의 모든 멤버십을 반환한다. 각 항목은 다음 필드를 포함한다.

- `workspaceId`
- `name`
- `description`
- `role`
- `isDefault`

다른 사용자의 워크스페이스는 결과에 포함하지 않는다. 현재 사용자 응답에는 `defaultWorkspaceId`를 추가하지 않고 이 목록의 `isDefault`로 기본값을 확인한다.

### 기본 워크스페이스 변경

`PUT /v1/users/me/default-workspace`

요청 본문:

```json
{
  "workspaceId": "0HZX2K7M9Q4AB"
}
```

사용자가 참여한 Workspace만 지정할 수 있다. 이미 기본값인 Workspace를 지정해도 성공하는 멱등 API다. 성공 응답에는 적용된 `workspaceId`를 담는다.

### 워크스페이스 정보 변경

`PUT /v1/workspaces/{workspaceId}`

요청 본문:

```json
{
  "name": "제품팀",
  "description": "제품 회의와 인터뷰 기록"
}
```

부분 변경이 아닌 전체 교체다. 이름은 항상 전달하며 설명은 명시적으로 `null`을 전달할 수 있다. 성공 응답은 변경된 Workspace 정보를 반환한다.

## 검증과 정규화

- API 요청 DTO는 이름에 `NotBlank`, 최대 100자 검증을 적용한다.
- 설명은 nullable이며 최대 1,000자로 검증한다.
- 도메인 생성과 변경 메서드에서도 동일한 불변식을 검증한다.
- 이름은 저장 전 앞뒤 공백을 제거한다.
- 설명은 앞뒤 공백을 제거하고 결과가 비면 `null`로 저장한다.
- Google 초기 이름도 동일한 도메인 규칙을 통과해야 한다.

## 오류 처리

Workspace application 예외와 API 오류 타입을 다음처럼 매핑한다.

- 유효하지 않은 이름 또는 설명: `400 Bad Request`
- 존재하지 않거나 사용자가 참여하지 않은 Workspace: `WORKSPACE_NOT_FOUND`, `404 Not Found`
- `MEMBER`의 Workspace 정보 변경: `WORKSPACE_ACCESS_DENIED`, `403 Forbidden`
- 인증 정보 없음: 기존 보안 처리의 `401 Unauthorized`
- 예상하지 못한 저장 또는 프로비저닝 실패: `500 Internal Server Error`

비멤버 요청에서는 Workspace 존재 여부를 구분하지 않아 다른 사용자의 리소스 존재를 노출하지 않는다.

## 트랜잭션과 일관성

- Google 신규 로그인 프로비저닝, Account 저장, Session 저장은 하나의 트랜잭션이다.
- 기본 Workspace 변경과 Workspace 정보 변경은 각각 독립된 쓰기 트랜잭션이다.
- 목록 조회는 read-only 트랜잭션이다.
- 중복 멤버십은 application 검사에만 의존하지 않고 DB 유니크 제약으로 최종 방어한다.
- 기본 Workspace는 User의 단일 필드이므로 여러 멤버십 행을 함께 갱신하지 않는다.
- Workspace 삭제는 이번 범위에 없으므로 기본 Workspace 삭제 시 재지정 정책도 후속 삭제 기능 설계에서 결정한다.

## 테스트

모든 테스트 메서드와 Kotest 스펙 이름은 한글로 작성한다.

### 단위 테스트

Kotest `DescribeSpec`과 MockK를 사용한다.

- Workspace 이름 공백 제거, 빈 값 거부, 100자 제한
- 설명의 `null` 정규화와 1,000자 제한
- Google 표시 이름이 길 때 초기 이름을 100자 이내로 생성
- Handler가 Workspace, 기본 Workspace가 지정된 User, ADMIN Member를 구성
- 자신의 멤버십으로 기본 Workspace 변경
- 기존 기본값 재지정의 멱등 성공
- 비멤버 Workspace를 기본값으로 지정할 때 거부
- ADMIN의 Workspace 정보 변경 성공
- MEMBER의 Workspace 정보 변경 거부
- 비멤버의 Workspace 정보 변경 시 찾을 수 없음 처리

### PostgreSQL 통합 테스트

`AbstractIntegrationTest`를 확장한다.

- Workspace와 WorkspaceMember의 13자리 TSID 생성
- 외래 키와 `(workspace_id, user_id)` 유니크 제약
- 역할 체크 제약
- Querydsl 목록 조회 시 다른 사용자의 데이터가 누출되지 않음
- 기본 Workspace 우선 정렬과 역할·기본 여부 projection
- Account 또는 Session 저장 실패를 유발했을 때 신규 User, Workspace, Member가 함께 롤백됨

### E2E 테스트

`AbstractE2eTest`를 확장하고 JUnit 5를 사용한다.

- 인증 사용자의 Workspace 목록 조회
- 기본 Workspace 변경 후 목록의 기본 여부 반영
- ADMIN의 Workspace 정보 변경 성공
- MEMBER 변경 요청의 `403 Forbidden`
- 비멤버 접근의 `404 Not Found`
- 잘못된 이름 또는 설명의 `400 Bad Request`

## 제외 범위

- 추가 Workspace 생성과 삭제
- 멤버 초대, 가입 수락, 역할 변경, 내보내기
- Workspace 소유권 개념과 `OWNER` 역할
- 세분화된 권한 시스템
- 마지막으로 열어 본 Workspace 저장
- 기존 사용자 백필과 마이그레이션 호환
- Workspace별 사용자 환경설정 테이블
