# 워크스페이스 OWNER 역할과 소유권 기반 설계

## 목표

워크스페이스 역할을 `OWNER`, `ADMIN`, `MEMBER`로 확장하고 모든 워크스페이스가 정확히 한 명의 OWNER를 갖도록 소유권 기반을 정비한다. 신규 워크스페이스 생성자는 OWNER가 되며, 사용자가 소속 워크스페이스를 하나도 가지지 않을 수 있도록 `defaultWorkspaceId`를 nullable로 전환한다.

이 설계는 기존 `2026-07-13-workspace-membership-design.md`와 `2026-07-14-additional-workspace-creation-api-design.md`의 다음 규칙을 대체한다.

- 최초 사용자와 추가 워크스페이스 생성자의 역할이 `ADMIN`이라는 규칙
- 지원 역할이 `ADMIN`, `MEMBER`뿐이라는 규칙
- `User.defaultWorkspaceId`가 항상 `NOT NULL`이라는 규칙
- 추가 워크스페이스 생성 결과의 `isDefault`가 항상 `false`라는 규칙

## 현재 상태

- `WorkspaceMemberRole`은 `ADMIN`, `MEMBER`만 지원한다.
- `workspace_members.role` 체크 제약도 `ADMIN`, `MEMBER`만 허용한다.
- Google 신규 사용자와 추가 워크스페이스 생성자는 ADMIN 멤버십을 가진다.
- `users.default_workspace_id`와 `User.defaultWorkspaceId`는 null을 허용하지 않는다.
- 관리자 검사는 `role == ADMIN` 직접 비교와 `requireAdmin`에 분산되어 있다.
- 멤버 역할 변경, 제거, 탈퇴, 소유권 이전 API는 아직 없다.

## 범위

- `OWNER`, `ADMIN`, `MEMBER` 역할 모델
- 기존 워크스페이스의 OWNER 백필
- 워크스페이스당 OWNER 최대 한 명을 보장하는 DB 제약
- 신규 워크스페이스 생성자를 OWNER로 지정
- 현재 Google 신규 사용자 프로비저닝에서 기본 워크스페이스 생성자를 OWNER로 지정
- `defaultWorkspaceId` nullable 전환
- 기본 워크스페이스가 없는 사용자의 추가 워크스페이스 생성 정책
- OWNER가 기존 ADMIN 관리 기능을 사용할 수 있도록 권한 검사 정비
- REST 응답과 REST Docs 계약에 OWNER 반영
- 마이그레이션, 권한, 생성 흐름의 단위·통합·E2E 테스트

## 제외 범위

- 멤버 초대와 초대 수락
- 명시적 신규 가입 확인과 SignupTicket
- 멤버 역할 변경 API
- 멤버 제거와 자발적 탈퇴 API
- 소유권 이전 API
- OWNER 변경 이력과 AuditLog
- 세분화된 capability 또는 별도 권한 테이블
- 프론트엔드 Orval 클라이언트 재생성

역할 변경, 제거, 탈퇴, 소유권 이전은 후속 멤버 관리 이슈에서 구현한다. 이번 범위에서는 사용되지 않는 `requireOwner`와 역할 전환 도메인 메서드를 미리 만들지 않는다.

## 제품 규칙

### 역할

- 모든 워크스페이스에는 정확히 한 명의 OWNER가 존재한다.
- OWNER는 ADMIN이 할 수 있는 모든 작업을 수행할 수 있다.
- OWNER와 ADMIN은 워크스페이스 이름과 설명을 변경할 수 있다.
- OWNER와 ADMIN은 기존 정책대로 프로젝트를 삭제할 수 있다.
- MEMBER는 기존 일반 멤버 권한만 가진다.
- 역할 변경과 소유권 이전은 후속 기능에서 OWNER 전용으로 제공한다.
- 후속 초대 기능에서는 OWNER가 ADMIN 또는 MEMBER를 초대하고, ADMIN은 MEMBER만 초대한다.

### 기본 워크스페이스

- 사용자는 소속 워크스페이스나 기본 워크스페이스 없이 존재할 수 있다.
- `defaultWorkspaceId`가 null인 사용자가 새 워크스페이스를 생성하면 그 워크스페이스를 기본값으로 지정한다.
- 기존 기본 워크스페이스가 있는 사용자가 새 워크스페이스를 생성하면 기존 기본값을 유지한다.
- 기본 워크스페이스가 없는 사용자의 워크스페이스 목록은 모든 항목을 `isDefault=false`로 반환한다.
- 기본 워크스페이스가 자동 지정된 생성 응답은 `isDefault=true`를 반환한다.

## 검토한 소유권 저장 방식

### 선택: WorkspaceMember 역할을 소유권의 원천으로 사용

`WorkspaceMember.role = OWNER`를 소유권의 유일한 원천으로 사용한다. PostgreSQL 부분 Unique Index로 워크스페이스당 OWNER가 최대 한 명만 존재하도록 하고, 생성·후속 이전 유스케이스의 트랜잭션 검증으로 최소 한 명을 유지한다.

현재 구조는 워크스페이스와 사용자 관계를 `WorkspaceMember`로 표현하므로 별도 소유자 필드를 만들지 않아도 된다. 소유자와 멤버십 정보가 이중화되지 않고 기존 Querydsl 조회도 역할만 확장하면 된다.

### 제외: workspaces.owner_user_id 추가

소유자 조회는 단순해지지만 `owner_user_id`와 OWNER 멤버십이 서로 어긋날 수 있다. 소유자가 해당 워크스페이스의 멤버인지 보장하려면 복합 외래 키나 추가 검증이 필요하고, 소유권 이전 시 두 위치를 원자적으로 갱신해야 한다.

### 제외: 별도 workspace_ownerships 테이블

소유권 이력이나 기간 모델에는 유리하지만 현재 필요한 것은 현재 소유자 한 명이다. 추가 테이블과 멤버십 동기화 규칙은 MVP 범위를 넘어선다.

## 데이터 모델

### WorkspaceMemberRole

역할은 다음 세 값으로 구성한다.

- `OWNER`
- `ADMIN`
- `MEMBER`

OWNER와 ADMIN이 관리 권한을 공유한다는 판단은 역할 도메인에 둔다. 서비스마다 `OWNER || ADMIN` 비교를 반복하지 않는다. OWNER 전용 판단은 실제 OWNER 전용 유스케이스가 생기는 후속 이슈에서 추가한다.

### WorkspaceMember

현재의 TSID 문자열 참조와 `(workspace_id, user_id)` 유니크 제약을 유지한다. 이번 범위에는 역할 변경 유스케이스가 없으므로 `role` 상태 변경 메서드를 추가하지 않는다.

### User

`defaultWorkspaceId`를 `String?`로 변경한다. 외부에서 임의로 변경하지 못하도록 setter 제한을 유지한다. 기존 `changeDefaultWorkspace(workspaceId: String)`는 실제 멤버십을 기본값으로 지정하는 현재 유스케이스에 계속 사용한다.

기본값 제거 메서드는 멤버 제거·탈퇴 기능이 생기는 후속 이슈에서 추가한다. 이번 범위에서 null은 기존 데이터가 아니라 앞으로 소속이 없는 사용자 상태와 새 워크스페이스 생성 분기를 표현한다.

## 데이터베이스 마이그레이션

기존 `V1__init.sql`과 `V2__rename_transcription_provider_error.sql`은 수정하지 않고 새 Flyway 마이그레이션을 추가한다.

마이그레이션은 다음 순서를 지킨다.

1. 각 워크스페이스에 멤버가 한 명 이상 존재하는지 검증한다.
2. 멤버가 없는 고아 워크스페이스가 하나라도 있으면 예외를 발생시켜 배포를 중단한다.
3. 기존 역할 체크 제약을 제거한다.
4. `OWNER`, `ADMIN`, `MEMBER`를 허용하는 체크 제약을 추가한다.
5. 워크스페이스별 가장 먼저 생성된 ADMIN을 OWNER로 승격한다.
6. ADMIN이 없는 워크스페이스는 가장 먼저 생성된 MEMBER를 OWNER로 승격한다.
7. 생성 시각이 같으면 멤버십 ID 오름차순으로 한 명을 선택한다.
8. `role = 'OWNER'`인 행에 적용되는 워크스페이스별 부분 Unique Index를 추가한다.
9. `users.default_workspace_id`의 `NOT NULL` 제약을 제거한다.

나머지 ADMIN과 MEMBER의 역할은 유지한다. 고아 워크스페이스를 자동 삭제하거나 임의 사용자에게 연결하지 않는다.

부분 Unique Index는 OWNER가 두 명 이상인 상태를 DB에서 차단한다. 현재 애플리케이션에는 멤버 삭제나 역할 변경 경로가 없고 모든 생성 경로가 OWNER를 함께 만들기 때문에 마이그레이션 완료 시점부터 이번 범위 안에서는 정확히 한 명이 유지된다. 후속 역할 변경·제거·이전 유스케이스는 Workspace 또는 관련 멤버 행 잠금과 애플리케이션 검증으로 OWNER가 0명이 되는 상태를 차단한다.

## 애플리케이션 설계

### CreateWorkspaceService

추가 워크스페이스 생성이라는 단일 유스케이스를 계속 담당한다. 다른 Service를 호출하지 않고 `UserRepository`, `WorkspaceRepository`, `WorkspaceMemberRepository`에 직접 의존한다.

처리 순서는 다음과 같다.

1. 인증 사용자 ID로 User를 조회한다.
2. User가 없으면 `UserNotFoundException`으로 실패한다.
3. Workspace를 생성하고 저장한다.
4. 생성 사용자의 OWNER WorkspaceMember를 저장한다.
5. User의 `defaultWorkspaceId`가 null이면 새 Workspace ID로 변경하고 저장한다.
6. 기본값을 이번 요청에서 지정했는지에 따라 `isDefault`를 계산한다.
7. OWNER 역할과 실제 `isDefault`를 담은 결과를 반환한다.

전체 처리를 하나의 트랜잭션으로 묶는다. User 조회, Workspace 저장, Member 저장 또는 기본값 저장 중 하나라도 실패하면 모든 변경을 롤백한다. 기존 기본 워크스페이스가 있으면 User를 갱신하지 않는다.

### ProvisionGoogleUserHandler

현재 Google 신규 사용자 프로비저닝 구조와 트랜잭션 경계는 유지하고, 생성하는 멤버십 역할만 ADMIN에서 OWNER로 바꾼다. OAuth 성공과 가입 확정을 분리하는 작업은 후속 신규 가입 이슈에서 담당한다.

### WorkspaceAccessHandler

현재 `requireMember`는 유지한다. `requireAdmin`은 역할 이름이 아니라 권한 의미가 드러나는 `requireManager`로 변경하고 OWNER와 ADMIN을 허용한다. MEMBER와 비멤버의 기존 오류 정책은 유지한다.

`UpdateWorkspaceService`는 직접 역할을 비교하지 않고 `WorkspaceAccessHandler.requireManager`를 사용한다. `DeleteProjectService`도 같은 Handler 메서드를 사용한다. 이는 공통 권한 로직을 Handler에 두고 `Service -> Handler -> Repository` 흐름을 따르게 한다.

## 조회와 API 계약

`WorkspaceQueryDao`의 목록과 상세 projection 구조는 유지한다. nullable 기본값 비교를 명시적으로 처리하여 `defaultWorkspaceId`가 null이면 모든 Workspace를 기본이 아닌 것으로 계산한다. 기본값이 있는 경우 기존처럼 기본 Workspace를 목록 앞에 배치한다.

다음 응답의 role enum에 OWNER를 추가한다.

- `POST /v1/workspaces`
- `GET /v1/workspaces`
- `GET /v1/workspaces/{workspaceId}`

신규 Workspace 생성 응답은 생성자 역할로 OWNER를 반환한다. `defaultWorkspaceId`가 null이어서 새 Workspace가 기본값으로 지정되면 `isDefault=true`, 기존 기본값을 유지하면 `isDefault=false`를 반환한다.

REST 계약은 기존 Spring REST Docs와 `restdocs-api-spec` 기반 DocsTest로 검증한다. Swagger/springdoc 어노테이션이나 수동 OpenAPI YAML은 추가하지 않는다. 생성 산출물인 `build/api-spec/openapi3.yml`은 커밋하지 않는다.

프론트엔드의 현재 생성 타입은 OWNER를 알지 못하므로 백엔드 단독 운영 배포는 프론트 계약 동기화 이후에 한다. 프론트 Orval 재생성 자체는 이번 백엔드 이슈에 포함하지 않는다.

## 오류와 일관성

- 인증 User가 존재하지 않으면 Workspace를 만들지 않고 `UserNotFoundException`으로 실패한다.
- MEMBER가 관리자 기능을 요청하면 기존 `WorkspaceAccessDeniedException`을 유지한다.
- 비멤버 요청은 기존처럼 Workspace 존재 여부를 노출하지 않는다.
- OWNER 중복 저장은 DB Unique Index 위반으로 최종 차단한다.
- 고아 Workspace가 발견되면 마이그레이션을 실패시켜 수동 확인을 요구한다.
- 고아 Workspace를 자동 삭제하거나 MEMBER를 임의로 생성하지 않는다.
- 생성 트랜잭션 일부가 실패하면 Workspace, OWNER 멤버십, 기본 Workspace 변경을 모두 롤백한다.

## 테스트 설계

모든 테스트 이름은 한글로 작성한다. 단위 테스트는 Kotest `DescribeSpec`과 MockK, 통합·E2E 테스트는 JUnit 5와 AssertJ를 사용한다.

### 마이그레이션 검증

실제 PostgreSQL에서 V2까지 마이그레이션한 별도 스키마에 기존 데이터를 넣은 다음 최신 버전으로 올리는 테스트를 작성한다.

- 복수 ADMIN 중 가장 오래된 ADMIN이 OWNER가 된다.
- 생성 시각이 같으면 ID가 작은 ADMIN이 OWNER가 된다.
- ADMIN이 없으면 가장 오래된 MEMBER가 OWNER가 된다.
- 나머지 ADMIN과 MEMBER는 유지된다.
- 고아 Workspace가 있으면 마이그레이션이 실패한다.
- 같은 Workspace에 두 번째 OWNER를 저장하면 DB가 거부한다.
- 서로 다른 Workspace에는 OWNER가 각각 존재할 수 있다.
- `default_workspace_id = null`인 User를 저장할 수 있다.

새 설치의 최종 제약은 기존 `InitialSchemaIT`에서 함께 검증한다. 백필 로직은 최종 스키마 테스트만으로 검증할 수 없으므로 V2에서 새 버전으로 실제 업그레이드하는 테스트를 별도로 둔다.

### 단위 테스트

- 추가 Workspace 생성자는 OWNER다.
- 기본 Workspace가 없는 사용자는 새 Workspace를 기본값으로 지정하고 `isDefault=true`를 반환한다.
- 기존 기본 Workspace가 있는 사용자는 기존 값을 유지하고 `isDefault=false`를 반환한다.
- OWNER와 ADMIN은 `requireManager`를 통과한다.
- MEMBER는 `requireManager`에서 거부된다.
- Google 프로비저닝 Handler는 OWNER 멤버십을 구성한다.

### 통합 테스트

- 멤버십 저장 실패 시 Workspace와 기본값 변경이 모두 롤백된다.
- User 저장 실패 시 Workspace와 OWNER 멤버십이 모두 롤백된다.
- nullable 기본 Workspace를 가진 사용자의 Workspace 목록 조회가 정상 동작한다.
- 현재 Google 신규 로그인 트랜잭션이 OWNER 멤버십을 저장한다.

### E2E 및 REST Docs 테스트

- Workspace 생성 응답과 DB 멤버십 역할이 OWNER다.
- 기본값이 없는 사용자의 첫 Workspace 생성 응답은 `isDefault=true`다.
- 기존 기본값이 있는 사용자의 추가 생성 응답은 `isDefault=false`다.
- OWNER와 ADMIN은 Workspace 정보를 변경할 수 있다.
- OWNER와 ADMIN은 프로젝트를 삭제할 수 있다.
- MEMBER의 관리자 요청은 `403 Forbidden`이다.
- 목록과 상세 응답에서 OWNER를 직렬화한다.
- REST Docs가 role enum에 OWNER를 포함한 OpenAPI 계약을 생성한다.

## 성공 기준

- 마이그레이션 후 모든 기존 Workspace에 OWNER가 정확히 한 명 존재한다.
- 신규 Workspace 생성자는 OWNER다.
- OWNER가 기존 ADMIN 관리 기능에서 거부되지 않는다.
- ADMIN의 기존 관리 권한은 유지된다.
- 사용자는 기본 Workspace 없이 저장되고 조회될 수 있다.
- 기본값이 없는 사용자의 새 Workspace는 자동으로 기본값이 되며 응답과 DB 상태가 일치한다.
- OWNER 중복, 고아 Workspace, 생성 트랜잭션 실패가 정의된 방식으로 처리된다.
- REST Docs/OpenAPI 계약과 단위·통합·E2E 테스트가 새 역할 모델과 일치한다.
