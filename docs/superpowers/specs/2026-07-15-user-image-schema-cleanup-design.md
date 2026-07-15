# 현재 사용자 이미지와 초기 스키마 정리 설계

## 배경

`User` 엔티티는 OAuth 프로필 이미지 주소를 nullable `image` 컬럼에 저장하지만 `GET /v1/users/me`의 Querydsl projection과 외부 응답에는 이 값이 포함되지 않는다. 초기 도메인 스캐폴딩에서 만든 Folder 계층과 `folders`, `folder_notes` 테이블은 현재 제품 기능에서 사용되지 않는다. 서비스가 아직 운영되지 않았으므로 새 migration을 덧붙이지 않고 `V1__init.sql`을 현재 모델과 조회 패턴에 맞게 정리할 수 있다.

OpenAI 실시간 전사 설계에서 WebSocket 계약 파일은 원래 `docs/api/asyncapi.yml`로 정했으나, 저장소에서 바로 찾고 검증할 수 있도록 루트 `asyncapi.yml`로 변경한다.

## 목표

- 현재 사용자 조회에서 저장된 프로필 이미지 정보를 반환한다.
- 사용하지 않는 Folder 코드와 DB 스키마를 완전히 제거한다.
- V1의 일반 인덱스를 실제 조회 조건과 정렬에 맞추고 중복 인덱스를 제거한다.
- AsyncAPI 문서의 기준 위치를 저장소 루트로 단순화한다.

## 제외 범위

- 사용자 이미지 업로드, 변경 또는 삭제 API
- 이미지 proxy, resize, CDN 변환과 URL 유효성 확인
- 사용자 이름·이메일·기본 Workspace 계약 변경
- 운영 DB migration 호환성 또는 데이터 이전
- 쿼리 실행 계획을 근거로 하지 않은 추가 인덱스 도입

## 현재 사용자 이미지 계약

`GET /v1/users/me`의 성공 응답 `data`에 다음 필드를 추가한다.

```json
{
  "userId": "0HZX2K7M9Q4AB",
  "name": "홍길동",
  "email": "me@example.com",
  "image": "https://images.example.com/profile.png"
}
```

`image`는 JSON 계약에서 required이면서 nullable인 문자열이다. 이미지가 없는 사용자는 필드를 생략하지 않고 다음처럼 반환한다.

```json
{
  "userId": "0HZX2K7M9Q4AB",
  "name": "홍길동",
  "email": "me@example.com",
  "image": null
}
```

기존 `User.image: String?`와 `users.image VARCHAR(255) NULL`을 그대로 사용한다. 새 이미지 모델이나 값 객체를 만들지 않는다. 데이터 흐름은 다음과 같다.

```text
users.image
  -> UserDaoImpl Querydsl selection
  -> CurrentUserInfoProjection.image: String?
  -> CurrentUserInfoResponse.image: String?
  -> AppResponse.data.image
```

`GetCurrentUserInfoService`의 책임과 `USER_NOT_FOUND`, 인증 실패 응답은 바꾸지 않는다.

## Folder 제거

Folder는 ID만 가진 스캐폴딩이며 실제 API, Note 배치, 조회 또는 권한 흐름에서 사용되지 않는다. 미래 기능을 위해 빈 계층과 테이블을 유지하지 않고 다음 코드를 제거한다.

- `note/domain/Folder.kt`
- `note/application/FolderRepository.kt`
- `note/application/GetFolderService.kt`
- `note/infra/persistence/FolderJpaRepository.kt`
- `note/infra/persistence/FolderRepositoryImpl.kt`
- Folder만을 검증하는 테스트와 fixture

`V1__init.sql`에서는 `folders`와 `folder_notes` 테이블, 두 테이블에만 속한 primary key와 foreign key를 제거한다. Note, Project 또는 다른 aggregate에 Folder 호환 필드나 빈 interface를 남기지 않는다.

## V1 스키마와 인덱스

현재 V1의 나머지 테이블은 실제 JPA 엔티티에 대응하므로 유지한다.

- `workspaces`
- `projects`
- `users`
- `workspace_members`
- `accounts`
- `sessions`
- `notes`
- `transcription_sessions`
- `transcript_segments`

조회 코드와 제약을 기준으로 인덱스를 다음처럼 정리한다.

### 유지 또는 변경

- Project 목록은 `workspace_id`로 필터하고 `created_at DESC, id DESC`로 정렬하므로 `idx_projects_workspace_created(workspace_id, created_at DESC, id DESC)`를 사용한다.
- Note 목록은 `project_id`로 필터하고 `created_at DESC, id DESC`로 정렬하므로 기존 `idx_notes_project_created(project_id, created_at DESC, id DESC)`를 유지한다.
- Note transcript는 session의 `note_id`를 필터하고 `started_at ASC NULLS FIRST, id ASC` 순서를 사용하므로 session 일반 인덱스를 `idx_transcription_sessions_note_started(note_id, started_at ASC NULLS FIRST, id ASC)`로 변경한다.
- 한 Note에 READY/ACTIVE session 하나만 허용하는 `uk_transcription_sessions_note_open` partial unique index는 동시성 불변식이므로 유지한다.
- 각 unique constraint와 primary key가 만드는 인덱스는 유지한다.

### 제거

- `idx_transcript_segments_session_sequence`는 동일 컬럼 순서의 unique constraint `uk_transcript_segments_session_sequence`가 이미 조회와 유일성을 지원하므로 제거한다.
- Folder 제거에 따라 `folders`, `folder_notes`의 제약과 암묵 인덱스도 함께 사라진다.

실제 운영 데이터가 없으므로 V1을 직접 수정한다. 별도 V2 migration이나 drop migration은 만들지 않는다.

## AsyncAPI 위치

Browser-Heymoa WebSocket 계약의 기준 파일은 저장소 루트 `asyncapi.yml`이다. 다음 참조를 모두 이 위치로 맞춘다.

- OpenAI 실시간 전사 설계와 구현 계획
- `TranscriptionWebSocketDocsTest` 및 `support/docs/asyncapi` 지원 코드
- 루트와 docs 지원 `AGENTS.md`
- CLI 검증 명령 `asyncapi validate asyncapi.yml`

REST OpenAPI 산출물 위치 `build/api-spec/openapi3.yml`은 변경하지 않는다.

## 테스트와 문서화

### 사용자 조회

- `UserDaoIT`는 이미지 URL이 Querydsl projection에 포함되는지 검증한다.
- `UserControllerDocsTest`는 `data.image`를 required + nullable 문자열, URI 예시로 문서화한다.
- `UserControllerE2eTest`는 이미지가 있는 사용자의 URL과 이미지가 없는 사용자의 `null`을 각각 검증한다.
- 기존 `USER_NOT_FOUND`와 401 문서 테스트는 유지한다.

### 스키마 정리

- Folder 관련 테스트와 참조를 제거한다.
- PostgreSQL 기반 전체 테스트로 V1과 JPA mapping의 정합성을 확인한다.
- Project/Note/Transcript QueryDao 통합 테스트를 유지해 변경한 인덱스가 지원하는 조회 순서를 고정한다.
- `rg`로 Folder 코드·테이블 참조와 중복 segment index가 남지 않았는지 확인한다.

### API 문서

- `openapi3.yml`에서 `CurrentUserResponse.image`가 required이면서 nullable인지 확인한다.
- WebSocket DTO 예제와 message schema는 루트 `asyncapi.yml`을 대상으로 검증한다.
- 공식 AsyncAPI CLI로 `asyncapi validate asyncapi.yml`을 실행한다.

## 오류 처리

이미지는 부가 정보이므로 null 자체가 오류가 아니다. 저장된 문자열을 그대로 반환하며 현재 사용자 조회 중 외부 이미지 서버에 접속하지 않는다. 따라서 이미지 때문에 새 application 예외, timeout 또는 fallback을 만들지 않는다.

Folder 제거는 아직 운영되지 않은 초기 스키마에만 적용한다. Folder 데이터 변환이나 호환 API는 만들지 않는다.

## 성공 기준

- 이미지가 있는 현재 사용자는 `/v1/users/me`에서 동일한 URL을 받는다.
- 이미지가 없는 현재 사용자는 `image: null`을 받는다.
- REST OpenAPI가 `image`를 required + nullable URI 문자열로 설명한다.
- Folder 관련 production/test 코드와 V1 테이블이 모두 제거된다.
- V1의 일반 인덱스가 실제 조회 필터·정렬과 일치하고 중복 segment index가 없다.
- 루트 `asyncapi.yml`과 이를 참조하는 테스트·문서·명령의 경로가 일치한다.
- 전체 테스트, OpenAPI 생성, AsyncAPI 검증과 formatting/build가 통과한다.
