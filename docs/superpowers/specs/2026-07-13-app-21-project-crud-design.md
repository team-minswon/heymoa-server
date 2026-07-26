# Project CRUD와 User/Auth 핵심 회귀 테스트 설계

## 목표

워크스페이스 멤버가 회의와 관련된 작업을 묶을 Project를 생성하고 조회하며 수정할 수 있게 한다. ADMIN은 Project를 삭제할 수 있다. 이번 단계에서는 Project 자체의 경계와 권한 모델을 먼저 완성하고, Note·결정사항·액션 아이템 연결은 후속 설계로 분리한다.

Project 기능을 추가하면서 인증 및 사용자 조회의 핵심 흐름도 회귀 테스트로 보강한다. 단순 getter, 프레임워크 동작, 같은 분기의 계층별 중복 검증은 제외하고 데이터 일관성과 인증 경계를 깨뜨릴 수 있는 흐름에 집중한다.

## 제품 규칙

- Project는 하나의 Workspace에 속한다.
- Workspace의 `ADMIN`, `MEMBER`는 Project를 조회하고 생성하며 수정할 수 있다.
- Workspace의 `ADMIN`만 Project를 삭제할 수 있다.
- Workspace 비멤버에게는 Workspace와 Project의 존재 여부를 노출하지 않는다.
- Project 이름은 같은 Workspace 안에서도 중복될 수 있다.
- Project 목록은 페이지네이션 없이 생성 시각 내림차순으로 반환한다.
- Project 수정은 이름과 설명을 함께 전달하는 전체 교체다.
- Project 삭제는 현재 DB 행을 실제로 제거하는 hard delete다.
- 향후 Project와 Note는 1:N 관계로 확장하지만 이번에는 관계 컬럼과 API를 추가하지 않는다.

## 범위

### 포함

- Workspace 하위 Project 생성
- Workspace의 Project 전체 목록 조회
- Project 상세 조회
- Project 이름과 설명 수정
- ADMIN의 Project 삭제
- Workspace 멤버십과 역할에 따른 접근 제어
- Project 도메인, application, persistence, presentation 테스트
- User/Auth 핵심 흐름의 회귀 테스트 보강
- 현재 운영 전 스키마에 맞춘 `V1__init.sql` 재작성

### 제외

- Project와 Note의 관계 및 `notes.project_id`
- Project 내 Note 타임라인
- 결정사항과 액션 아이템
- 검색, 필터, 페이지네이션
- Project 보관, 복구, soft delete
- Project별 멤버와 별도 권한
- Workspace 삭제 시 Project 처리 정책
- 불필요한 getter/setter 및 단순 저장 테스트

## 도메인 모델

### Project

`Project`는 `com.heymoa.project.domain`에 두고 `AuditableEntity`를 상속한다.

- `id: String?`: Hypersistence Utils `@Tsid`로 생성하는 13자리 공개 식별자
- `workspaceId: String`: Project가 속한 Workspace의 13자리 TSID
- `name: String`: 앞뒤 공백을 제거한 1~100자 이름
- `description: String?`: 앞뒤 공백을 제거한 최대 1,000자 설명
- `createdAt`, `updatedAt`: 공통 감사 시각

빈 문자열이나 공백만 있는 설명은 `null`로 정규화한다. 이름은 전역 또는 Workspace 범위의 유니크 제약을 두지 않는다.

Workspace 엔티티의 캡슐화 패턴과 동일하게 private constructor와 정적 팩토리 메서드를 사용한다.

- `Project.create(workspaceId, name, description)`만 외부 생성 수단으로 제공한다.
- 생성자에서 식별자와 이름, 설명을 검증하고 정규화한다.
- 변경 가능한 필드는 `final var`와 `private set`으로 선언한다.
- `update(name, description)` 도메인 메서드가 수정 시에도 같은 불변식을 적용한다.
- JPA 객체 연관관계 대신 `workspaceId` 문자열을 저장한다.

## 데이터베이스

서비스가 운영 전이므로 별도 Flyway 버전을 추가하지 않고 `V1__init.sql`을 현재 최종 모델에 맞게 재작성한다.

`projects` 테이블은 다음 컬럼과 제약을 가진다.

- `id VARCHAR(13) PRIMARY KEY`
- `workspace_id VARCHAR(13) NOT NULL`
- `name VARCHAR(100) NOT NULL`
- `description VARCHAR(1000) NULL`
- `created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL`
- `updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL`
- `workspace_id`에서 `workspaces.id`를 참조하는 외래 키
- Workspace별 목록 조회를 위한 `(workspace_id, created_at DESC)` 인덱스

Project 이름에는 유니크 제약을 두지 않는다. 이번 범위에서 Workspace 삭제 API는 없으므로 외래 키의 cascade 삭제도 지정하지 않는다.

`notes` 테이블은 변경하지 않는다. 향후 Note 모델을 구체화할 때 `project_id`의 nullable 여부와 Project 삭제 정책을 함께 결정한다.

## 애플리케이션 구조

프로젝트 표준인 단일 기능 Service 패턴을 적용한다.

### WorkspaceAccessHandler

여러 Project Service가 반복해서 수행하는 Workspace 접근 검증을 application 계층의 `WorkspaceAccessHandler`로 분리한다. Handler는 `WorkspaceMemberRepository`에 직접 의존한다.

- 멤버십이 없으면 `WorkspaceNotFoundException`을 던진다.
- 일반 접근은 `ADMIN`, `MEMBER`를 모두 허용한다.
- ADMIN 접근은 멤버십을 확인한 뒤 역할이 `ADMIN`이 아니면 `WorkspaceAccessDeniedException`을 던진다.

Project Service는 다른 Service를 호출하지 않고 이 Handler와 Project Repository 또는 Query DAO에 의존한다.

### CreateProjectService

1. 인증 사용자와 경로의 Workspace에 대한 멤버십을 확인한다.
2. `Project.create(...)`로 Project를 생성한다.
3. ProjectRepository에 저장한다.
4. 생성된 Project 결과를 반환한다.

`ADMIN`, `MEMBER` 모두 호출할 수 있으며 쓰기 트랜잭션으로 실행한다.

### GetProjectsService

1. Workspace 멤버십을 확인한다.
2. ProjectQueryDao에서 해당 Workspace의 Project를 생성 시각 내림차순으로 조회한다.

페이지네이션 없이 전체 결과를 반환하며 read-only 트랜잭션으로 실행한다.

### GetProjectService

1. Workspace 멤버십을 확인한다.
2. ProjectQueryDao에서 `workspaceId`와 `projectId`가 모두 일치하는 Project를 조회한다.
3. 일치하는 Project가 없으면 `ProjectNotFoundException`을 던진다.

read-only 트랜잭션으로 실행한다.

### UpdateProjectService

1. Workspace 멤버십을 확인한다.
2. ProjectRepository에서 `workspaceId`와 `projectId`가 모두 일치하는 Project를 조회한다.
3. 일치하는 Project가 없으면 `ProjectNotFoundException`을 던진다.
4. `Project.update(name, description)`으로 전체 교체한다.
5. 변경 결과를 반환한다.

`ADMIN`, `MEMBER` 모두 호출할 수 있으며 쓰기 트랜잭션으로 실행한다. JPA dirty checking을 사용하므로 수정 후 의미 없는 재저장은 요구하지 않는다.

### DeleteProjectService

1. Workspace ADMIN 권한을 확인한다.
2. ProjectRepository에서 `workspaceId`와 `projectId`가 모두 일치하는 Project를 조회한다.
3. 일치하는 Project가 없으면 `ProjectNotFoundException`을 던진다.
4. Project 행을 삭제한다.

쓰기 트랜잭션으로 실행한다. `MEMBER`는 `403 Forbidden`, 비멤버는 `404 Not Found`를 받는다.

## Persistence 경계

### ProjectRepository

상태 변경에 필요한 최소 기능을 제공한다.

- Project 저장
- `workspaceId`, `projectId`로 Project 조회
- Project 삭제

Spring Data JPA용 `ProjectJpaRepository`와 application 포트 구현체인 `ProjectRepositoryImpl`로 구성한다.

### ProjectQueryDao

API 조회에 최적화된 projection을 반환하며 상태를 변경하지 않는다.

- Workspace의 Project 목록 조회
- Workspace와 Project ID가 일치하는 상세 조회

Querydsl `JPAQueryFactory`와 `@QueryProjection` 기반 DTO를 사용한다. 목록은 `createdAt DESC`, 동률이면 `id DESC`로 정렬해 결과 순서를 결정적으로 만든다.

## API 계약

모든 API는 인증이 필요하다. 외부 식별자는 13자리 TSID 문자열로 처리한다. application Result/Projection이나 domain 객체를 직접 노출하지 않고 Controller에서 presentation Response DTO로 변환한다. OpenAPI 어노테이션은 presentation 계층에만 둔다.

### Project 생성

`POST /v1/workspaces/{workspaceId}/projects`

요청:

```json
{
  "name": "모바일 앱 출시",
  "description": "출시 전 회의와 후속 작업을 관리한다."
}
```

성공 시 `201 Created`와 생성된 Project를 반환한다.

### Project 목록 조회

`GET /v1/workspaces/{workspaceId}/projects`

해당 Workspace의 모든 Project를 생성 시각 최신순으로 반환한다. 별도 페이지네이션 메타데이터는 포함하지 않는다.

### Project 상세 조회

`GET /v1/workspaces/{workspaceId}/projects/{projectId}`

경로의 Workspace에 속한 Project만 반환한다.

### Project 수정

`PUT /v1/workspaces/{workspaceId}/projects/{projectId}`

요청은 생성 요청과 같은 필드를 사용한다. `name`은 항상 전달하고 `description`에는 명시적으로 `null`을 전달할 수 있다. 성공 시 변경된 Project를 반환한다.

### Project 삭제

`DELETE /v1/workspaces/{workspaceId}/projects/{projectId}`

ADMIN만 호출할 수 있다. 성공 시 응답 본문 없이 `204 No Content`를 반환한다.

### 응답 필드

Project 응답에는 다음 필드를 포함한다.

- `projectId`
- `workspaceId`
- `name`
- `description`
- `createdAt`
- `updatedAt`

목록 응답은 `projects` 배열로 Project 응답을 감싼다.

## 검증과 오류 처리

- 이름이 비었거나 100자를 넘으면 `400 Bad Request`
- 설명이 1,000자를 넘으면 `400 Bad Request`
- 13자리가 아닌 path TSID는 presentation 검증에서 `400 Bad Request`
- Workspace 멤버십이 없으면 `WORKSPACE_NOT_FOUND`, `404 Not Found`
- Project가 없거나 경로의 Workspace에 속하지 않으면 `PROJECT_NOT_FOUND`, `404 Not Found`
- MEMBER가 Project를 삭제하면 `WORKSPACE_ACCESS_DENIED`, `403 Forbidden`
- 인증 정보가 없으면 기존 보안 처리의 `401 Unauthorized`
- 예상하지 못한 DB 오류는 `500 Internal Server Error`

다른 Workspace의 Project ID를 조합한 요청은 Project 존재 여부를 노출하지 않고 `PROJECT_NOT_FOUND`로 처리한다.

요청 DTO와 domain 양쪽에서 이름과 설명의 불변식을 검증한다. path TSID 길이는 Controller에서 검증한다.

## User/Auth 핵심 회귀 테스트

Project 구현과 별개로 기존 User/Auth의 핵심 흐름에서 빠진 테스트를 보강한다. 기존 테스트가 같은 분기를 충분히 검증하면 새 테스트를 중복 추가하지 않고 필요한 assertion만 보완한다.

### OAuth2 로그인

- 신규 Google 로그인 성공 시 User, Account, 기본 Workspace, ADMIN WorkspaceMember, Session이 하나의 흐름으로 생성된다.
- 신규 로그인 중 Session 저장이 실패하면 User, Account, Workspace, WorkspaceMember가 모두 롤백된다.
- 기존 Google 계정 로그인은 User와 Account를 중복 생성하지 않고 새 Session만 만든다.

### Refresh token

- 유효한 refresh token은 비관적 락으로 Session을 조회하고 저장된 token, 만료 시각, 접속 정보를 회전한 뒤 새 access/refresh token을 반환한다.
- refresh token 누락, 조회 실패, 폐기, 만료 분기는 각각 거부된다.
- 암호학이나 해시 라이브러리 자체가 아니라 Service의 분기와 상태 변경만 검증한다.

### Logout

- 존재하는 Session은 폐기 시각을 기록한다.
- refresh token이 없거나 대응 Session이 없어도 멱등 성공한다.
- API 성공 응답은 access/refresh cookie 만료 헤더를 내려준다. 쿠키 라이브러리의 모든 직렬화 속성을 반복 검증하지 않는다.

### 현재 사용자와 인증 경계

- 인증 사용자는 `/v1/users/me`에서 자신의 사용자 정보만 조회한다.
- 존재하지 않는 사용자 ID는 `USER_NOT_FOUND`로 처리한다.
- 인증되지 않은 `/v1/users/me`와 Project API 요청은 `401 Unauthorized`를 반환한다.

## Project 테스트 전략

모든 테스트 메서드와 Kotest 스펙 이름은 한글로 작성한다. 단위 테스트는 Kotest `DescribeSpec`과 MockK를 사용하고, 통합/E2E 테스트는 공통 추상 테스트 클래스를 확장한 JUnit 5 테스트로 작성한다. 통합 테스트 파일명은 대상 클래스 이름에 `IT`, E2E 테스트는 `E2eTest`를 붙인다. JUnit 검증에는 AssertJ `assertThat`을 사용한다.

### 도메인 단위 테스트

- 이름 공백 제거, 빈 값 거부, 100자 제한
- 설명의 `null` 정규화와 1,000자 제한
- 수정 시에도 생성과 같은 불변식 적용

### Service 단위 테스트

- ADMIN과 MEMBER의 생성 및 수정 허용
- ADMIN의 삭제 허용
- MEMBER의 삭제 거부
- 비멤버의 접근 차단
- 경로 Workspace와 Project 소속이 다를 때 찾을 수 없음 처리

단순 위임만 하는 조회 Service는 별도 단위 테스트를 만들지 않고 Query DAO 통합 테스트와 E2E 테스트로 검증한다.

### PostgreSQL 통합 테스트

- Project ID가 13자리 TSID로 생성됨
- 존재하지 않는 Workspace ID 저장을 외래 키가 거부함
- ProjectQueryDao가 다른 Workspace의 Project를 노출하지 않음
- 목록이 생성 시각과 ID의 내림차순으로 정렬됨
- Workspace와 Project ID를 함께 제한한 상세 조회

### E2E 테스트

- MEMBER의 Project 생성, 목록, 상세, 수정 성공
- ADMIN의 Project 삭제 성공과 삭제 후 상세 조회 `404`
- MEMBER의 삭제 요청 `403`
- 비멤버 요청 `404`
- 다른 Workspace의 Project ID를 조합한 요청 `404`
- 잘못된 이름, 설명, path TSID의 `400`
- 인증 없는 요청의 `401`

## 후속 확장 방향

다음 기능 주기에서 Project 1:N Note 관계를 별도 설계한다. 그때 다음 결정을 함께 내린다.

- Note가 반드시 Project에 속하는지 또는 미분류 Note를 허용하는지
- Project 상세에서 Note를 함께 반환할지 별도 타임라인 endpoint를 둘지
- Project 삭제를 보관 방식으로 바꿀지
- Note에서 추출된 Decision과 ActionItem의 소유 및 상태 모델

이번 구현은 이 결정을 미리 고정하는 컬럼, 추상화, API를 만들지 않는다.
