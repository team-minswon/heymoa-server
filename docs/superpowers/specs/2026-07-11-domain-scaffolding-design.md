# Workspace, Note, Transcription 도메인 스캐폴딩 설계

## 목표

향후 유스케이스 개발을 위한 최소 골격으로 workspace, note, transcription 기능 패키지와 기본 계층 코드를 생성한다.

## 패키지 구조

- `com.heymoa.workspace`: `Workspace`, `WorkspaceMember`
- `com.heymoa.note`: `Note`, `Folder`
- `com.heymoa.transcription`: `TranscriptionSession`, `TranscriptSegment`

각 상위 기능 패키지는 `presentation/api`, `application`, `domain`, `infra/persistence` 계층을 가진다.

## 계층별 코드

각 엔티티마다 다음 최소 코드를 생성한다.

- domain: ID만 가진 JPA 엔티티
- application: `findById`를 제공하는 Repository와 단일 조회 Service
- infra: Spring Data `JpaRepository`와 application Repository 구현체
- presentation: endpoint가 없는 `@RestController` 골격

엔티티 ID는 외부 노출 가능성을 고려해 `@Id`, Hypersistence Utils `@Tsid`, `VARCHAR(13)` 매핑을 사용하는 nullable `String`으로 선언한다. 실제 필드, DTO, 예외, API endpoint는 추가하지 않는다.

## Note와 Folder 관계

Kotlin/JPA 코드에는 `@ManyToMany`를 비롯한 연관관계를 선언하지 않는다. Flyway의 `folder_notes` 조인 테이블만 관계를 관리한다.

- `folder_notes.folder_id`는 `folders.id`를 참조한다.
- `folder_notes.note_id`는 `notes.id`를 참조한다.
- `(folder_id, note_id)` 복합 기본 키로 중복 관계를 방지한다.
- 별도 `FolderNote` 엔티티는 만들지 않는다.

## Flyway

이미 적용된 `V1__init.sql`을 변경하지 않고 새 마이그레이션을 추가한다. 새 마이그레이션은 `workspaces`, `workspace_members`, `notes`, `folders`, `folder_notes`, `transcription_sessions`, `transcript_segments` 테이블을 생성한다. 코드에 매핑되는 여섯 엔티티 테이블은 `VARCHAR(13)` ID 기본 키만 가지며, 조인 테이블만 두 외래 키를 가진다.

## 검증

PostgreSQL 통합 테스트로 Flyway 마이그레이션, Hibernate schema validation, 여섯 엔티티의 13자리 TSID 생성을 확인한다. 전체 포맷 검사, 테스트, 빌드도 실행한다.
