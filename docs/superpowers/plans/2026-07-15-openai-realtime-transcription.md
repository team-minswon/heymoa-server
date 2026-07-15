# OpenAI Realtime Transcription Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 현재 사용자 조회에 nullable 프로필 이미지를 포함하고 초기 스키마의 미사용 Folder를 제거한 뒤, 브라우저 PCM16 오디오를 OpenAI `gpt-realtime-whisper`로 전사하는 단일 서버 MVP와 REST/AsyncAPI 계약을 구현한다.

**Architecture:** 현재 사용자 이미지는 기존 `users.image`를 Querydsl projection과 presentation response까지 직접 전달하고, 미사용 Folder 계층과 V1 테이블은 호환 계층 없이 제거한다. REST는 전사 세션 생성·상태·확정 transcript 조회를 담당하고, 브라우저와 서버는 하나의 raw WebSocket에서 binary PCM과 JSON command/event를 양방향으로 교환한다. application의 `TranscriptionStreamHandler`가 session별 runtime correlation과 commit/drain을 조율하며, infra의 구체 `OpenAiRealtimeTranscriptionClient`가 Java 21 `HttpClient.WebSocket`으로 OpenAI wire protocol만 처리한다.

**Tech Stack:** Kotlin 2.3, Java 21, Spring Boot 3.5, Spring MVC/WebSocket/Security, JPA, Querydsl 7, PostgreSQL, Flyway, Micrometer, Jackson, REST Docs, restdocs-api-spec, AsyncAPI 3.0, Kotest/MockK, JUnit 5/AssertJ, Testcontainers, OkHttp MockWebServer(test only)

## Global Constraints

- 모든 shell 명령은 프로젝트 규칙에 따라 `rtk`로 시작한다.
- 승인된 설계 `docs/superpowers/specs/2026-07-15-openai-realtime-transcription-design.md`와 `docs/superpowers/specs/2026-07-15-user-image-schema-cleanup-design.md`가 기준이며, 이전 2026-07-13 설계와 충돌하면 이 설계를 따른다.
- 브라우저 오디오는 signed PCM16, 24 kHz, mono, little-endian이며 서버는 decode나 resampling을 수행하지 않는다.
- OpenAI 모델은 `gpt-realtime-whisper`, language는 `ko`, 기본 delay는 `low`로 고정한다.
- OpenAI 외 공급자, 원본 오디오 저장, 자동 재연결, provider failover, 다중 서버 lease를 추가하지 않는다.
- `StreamingSttClient`, `StreamingSttConnection`, `StreamingSttEvent`, `AudioArchive`, `AudioArchiveSink`, `AudioFormat`과 local/test Fake 구현을 최종 결과에서 제거한다.
- OpenAI client/connection/event는 구체 타입으로 만들고 공급자 중립 interface나 model strategy를 만들지 않는다.
- `Service -> Service` 호출을 만들지 않고 재사용·조율 로직은 `Handler`에 둔다.
- final 하나의 저장과 session activate/complete/interrupt는 각각 짧은 transaction이며 외부 WebSocket 작업을 transaction 안에서 기다리지 않는다.
- partial과 OpenAI `item_id`/`event_id`, runtime `utteranceId`는 DB에 저장하지 않는다.
- 외부 식별자는 13자리 Crockford Base32 TSID 문자열이다.
- 단위 테스트는 Kotest `DescribeSpec`/MockK, 통합·E2E는 JUnit 5/AssertJ와 기존 추상 테스트 기반을 사용하고 모든 테스트 이름은 한글로 쓴다.
- `/v1/users/me`의 `data.image`는 응답에 항상 존재하는 required 필드이고 값은 nullable URI 문자열이다.
- Folder 기능의 entity/controller/service/repository와 V1의 `folders`, `folder_notes` 테이블을 모두 제거한다.
- REST 계약은 REST Docs + restdocs-api-spec으로 `build/api-spec/openapi3.yml`을 만들고, WebSocket 계약은 저장소 루트의 source-controlled `asyncapi.yml`로 관리한다.
- build 산출물, API key, 오디오 원문, transcript 전문을 Git이나 log에 남기지 않는다.

## File Structure

### User and initial schema cleanup

- `user/application/dto/CurrentUserInfoProjection.kt`: nullable image를 포함하는 조회 projection
- `user/infra/persistence/UserDaoImpl.kt`: `users.image`를 함께 조회하는 Querydsl DAO
- `user/presentation/api/dto/CurrentUserInfoResponse.kt`: required-but-nullable image API 계약
- `user/**/UserDaoIT.kt`, `UserControllerDocsTest.kt`, `UserControllerE2eTest.kt`: DB, 문서, 직렬화 경계 검증
- `note/**/Folder*.kt`: 사용되지 않아 전부 삭제할 Folder 코드
- `V1__init.sql`: Folder 테이블 제거와 실제 조회 순서에 맞춘 초기 인덱스

### Domain and REST

- `transcription/domain/TranscriptionSession.kt`: 오디오 메타데이터 없는 READY/ACTIVE/terminal 상태 전이
- `transcription/domain/TranscriptSegment.kt`: non-null PCM 구간 timestamp를 가진 final segment
- `transcription/domain/TranscriptionSessionEndReason.kt`: `READY_TIMEOUT`, client, OpenAI, internal 종료 사유
- `transcription/application/StartTranscriptionSessionService.kt`: body 없는 READY session 생성
- `transcription/application/TranscriptionSessionLifecycleHandler.kt`: 접속 가능 확인, activate, complete, interrupt transaction
- `transcription/application/PersistTranscriptSegmentHandler.kt`: final segment별 독립 transaction
- `transcription/application/RecoverTranscriptionSessionsHandler.kt`: 시작 시 남은 READY/ACTIVE 정리
- `transcription/presentation/api/**`: body 없는 create와 non-null transcript timestamp 계약
- `V1__init.sql`: 제거된 audio column, 새 enum check, non-null timestamp 제약

### OpenAI adapter

- `transcription/infra/openai/OpenAiRealtimeTranscriptionClient.kt`: 인증된 WebSocket 연결, session.update, ready timeout
- `transcription/infra/openai/OpenAiRealtimeTranscriptionConnection.kt`: append/commit/close의 구체 connection
- `transcription/infra/openai/OpenAiRealtimeTranscriptionEvent.kt`: 사용하는 OpenAI server event만 표현
- `transcription/infra/openai/OpenAiRealtimeMessageCodec.kt`: exact JSON encode/decode와 필수 필드 검증
- `transcription/infra/openai/OpenAiRealtimeTranscriptionException.kt`: connection/protocol failure
- `transcription/infra/openai/OpenAiTranscriptionDelay.kt`: 공식 delay enum
- `transcription/infra/TranscriptionProperties.kt`: endpoint/key/delay/timeout/commit 설정

### Runtime and WebSocket

- `transcription/application/TranscriptionStreamHandler.kt`: runtime registry, PCM byte boundary, item correlation, ordered final, stop drain
- `transcription/application/dto/TranscriptionStreamEvent.kt`: browser로 전달할 application event
- `transcription/presentation/ws/TranscriptionWebSocketHandler.kt`: 인증 principal/path, frame parse, event serialize, close status
- `transcription/presentation/ws/dto/**`: commit/stop과 connected/partial/final/completed/error JSON DTO
- `transcription/infra/TranscriptionMetrics.kt`: connection/session/commit/latency/byte metric

### Contract and test support

- `asyncapi.yml`: Browser-Heymoa AsyncAPI 3.0 계약
- `src/test/kotlin/com/heymoa/support/docs/asyncapi/AsyncApiContract.kt`: message schema/example 검증 지원
- `src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md`: AsyncAPI 테스트 작성 지침
- `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketDocsTest.kt`: 실제 DTO 직렬화와 AsyncAPI 검증
- `src/test/kotlin/com/heymoa/support/openai/MockOpenAiRealtimeServer.kt`: test-only local upstream WebSocket
- `src/test/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionClientTest.kt`: adapter contract test
- `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandlerE2eTest.kt`: security/DB/raw WS/mock upstream 핵심 흐름
- `src/test/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionSmokeTest.kt`: opt-in real API smoke test

---

### Task 1: Expose the Current User Image Contract

**Files:**
- Modify: `src/main/kotlin/com/heymoa/user/application/dto/CurrentUserInfoProjection.kt`
- Modify: `src/main/kotlin/com/heymoa/user/infra/persistence/UserDaoImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/user/presentation/api/dto/CurrentUserInfoResponse.kt`
- Modify: `src/test/kotlin/com/heymoa/user/infra/persistence/UserDaoIT.kt`
- Modify: `src/test/kotlin/com/heymoa/user/presentation/api/UserControllerDocsTest.kt`
- Modify: `src/test/kotlin/com/heymoa/user/presentation/api/UserControllerE2eTest.kt`

**Interfaces:**
- Produces: `CurrentUserInfoProjection(userId: String, name: String, email: String, image: String?)`
- Produces: `CurrentUserInfoResponse(userId: String, name: String, email: String, image: String?)`
- Produces: `/v1/users/me` response field `data.image`, required in the object and nullable in value
- Consumes: existing `users.image VARCHAR(255) NULL` and `User.image: String?`

- [ ] **Step 1: Write failing DAO and E2E tests for both image states**

Change the first `UserDaoIT` fixture to store an image and assert it is projected:

```kotlin
val target = userJpaRepository.saveAndFlush(
    User(
        "홍길동",
        "target@example.com",
        "https://cdn.heymoa.com/profiles/member.png",
        requireNotNull(workspace.id),
    ),
)

val result = userDao.findCurrentUserInfo(requireNotNull(target.id))

assertThat(result).isNotNull
assertThat(result?.image).isEqualTo("https://cdn.heymoa.com/profiles/member.png")
```

In `UserControllerE2eTest`, make the existing success test store the same URL and assert:

```kotlin
.body("data.image", equalTo("https://cdn.heymoa.com/profiles/member.png"))
```

Add a second authenticated E2E test using `image = null`; verify the key exists with a JSON null rather than disappearing:

```kotlin
given()
    .cookie(authProperties.accessToken.cookie.name, tokenProvider.issueAccessToken(requireNotNull(user.id)))
    .get("/v1/users/me")
    .then()
    .statusCode(200)
    .body("data", hasKey("image"))
    .body("data.image", nullValue())
```

Add static imports for Hamcrest `hasKey` and `nullValue` beside the existing `equalTo` import.

- [ ] **Step 2: Run focused tests and verify RED**

```bash
rtk ./gradlew test \
  --tests 'com.heymoa.user.infra.persistence.UserDaoIT' \
  --tests 'com.heymoa.user.presentation.api.UserControllerE2eTest'
```

Expected: compilation or assertion failure because projection/response and DAO selection do not yet contain `image`.

- [ ] **Step 3: Propagate image through DAO projection and response**

Use these exact final types:

```kotlin
data class CurrentUserInfoProjection @QueryProjection constructor(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
)

data class CurrentUserInfoResponse(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
) {
    companion object {
        fun from(projection: CurrentUserInfoProjection) = CurrentUserInfoResponse(
            userId = projection.userId,
            name = projection.name,
            email = projection.email,
            image = projection.image,
        )
    }
}
```

Add `user.image` as the fourth argument of `QCurrentUserInfoProjection` in `UserDaoImpl`. Do not add a fallback URL and do not add global Jackson inclusion settings; the API must serialize the `image` key even when its value is null.

- [ ] **Step 4: Document image as required and nullable with a concrete example**

Return an image URL from the successful `UserControllerDocsTest` mock and add the assertion and descriptor:

```kotlin
CurrentUserInfoProjection(
    userId = DocsFixtures.MEMBER_ID,
    name = DocsFixtures.MEMBER_NAME,
    email = DocsFixtures.MEMBER_EMAIL,
    image = "https://cdn.heymoa.com/profiles/member.png",
)

.andExpect(jsonPath("$.data.image").value("https://cdn.heymoa.com/profiles/member.png"))

fieldWithPath("data.image")
    .description("사용자 프로필 이미지 URL. 등록되지 않은 경우 null")
    .docsField(
        type = JsonFieldType.STRING,
        nullable = true,
        example = "https://cdn.heymoa.com/profiles/member.png",
        format = "uri",
    )
```

Do not mark this descriptor optional. Update every other `CurrentUserInfoProjection` construction in tests with an explicit `image` argument.

- [ ] **Step 5: Regenerate Querydsl and verify runtime plus OpenAPI**

```bash
rtk ./gradlew clean test \
  --tests 'com.heymoa.user.infra.persistence.UserDaoIT' \
  --tests 'com.heymoa.user.presentation.api.UserControllerDocsTest' \
  --tests 'com.heymoa.user.presentation.api.UserControllerE2eTest'
rtk ./gradlew openapi3
rtk rg -n -C 8 "data.image|image:" build/api-spec/openapi3.yml
```

Expected: all three test classes PASS; generated schema contains `image` in `required`, with `nullable: true`, `format: uri`, and the URL example.

- [ ] **Step 6: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/user src/test/kotlin/com/heymoa/user
rtk git commit -m "feat: include image in current user response"
```

---

### Task 2: Remove Folder and Align the Initial Schema Indexes

**Files:**
- Delete: `src/main/kotlin/com/heymoa/note/domain/Folder.kt`
- Delete: `src/main/kotlin/com/heymoa/note/application/FolderRepository.kt`
- Delete: `src/main/kotlin/com/heymoa/note/application/GetFolderService.kt`
- Delete: `src/main/kotlin/com/heymoa/note/infra/persistence/FolderJpaRepository.kt`
- Delete: `src/main/kotlin/com/heymoa/note/infra/persistence/FolderRepositoryImpl.kt`
- Delete: `src/main/kotlin/com/heymoa/note/presentation/api/FolderController.kt`
- Modify: `src/main/resources/db/migration/V1__init.sql`
- Test: `src/test/kotlin/com/heymoa/support/InitialSchemaIT.kt`

**Interfaces:**
- Produces: a V1 schema containing only `workspaces`, `projects`, `users`, `workspace_members`, `accounts`, `sessions`, `notes`, `transcription_sessions`, and `transcript_segments`
- Produces: `idx_projects_workspace_created` on `(workspace_id, created_at DESC, id DESC)`
- Produces: `idx_transcription_sessions_note_started` on `(note_id, started_at ASC NULLS FIRST, id ASC)`
- Retains: `idx_notes_project_created` and partial unique `uk_transcription_sessions_note_open`
- Consumes: current Querydsl sort order in project, note, and transcript queries

- [ ] **Step 1: Add a failing migration schema contract test**

Create `InitialSchemaIT` using the existing Testcontainers-backed `AbstractIntegrationTest` and injected `JdbcTemplate`:

```kotlin
class InitialSchemaIT(private val jdbcTemplate: JdbcTemplate) : AbstractIntegrationTest() {
    @Test
    fun `초기 스키마는 사용 중인 테이블만 생성한다`() {
        val tables = jdbcTemplate.queryForList(
            """
            SELECT table_name
            FROM information_schema.tables
            WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
            """.trimIndent(),
            String::class.java,
        )

        assertThat(tables).contains(
            "workspaces", "projects", "users", "workspace_members", "accounts",
            "sessions", "notes", "transcription_sessions", "transcript_segments",
        )
        assertThat(tables).doesNotContain("folders", "folder_notes")
    }

    @Test
    fun `초기 인덱스는 실제 조회 정렬과 중복 없이 일치한다`() {
        val definitions = jdbcTemplate.queryForList(
            "SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = 'public'",
        ).associate { it.getValue("indexname") as String to it.getValue("indexdef") as String }

        assertThat(definitions.getValue("idx_projects_workspace_created"))
            .contains("workspace_id", "created_at DESC", "id DESC")
        assertThat(definitions.getValue("idx_transcription_sessions_note_started"))
            .contains("note_id", "started_at NULLS FIRST", "id")
        assertThat(definitions).containsKeys(
            "idx_notes_project_created",
            "uk_transcription_sessions_note_open",
            "uk_transcript_segments_session_sequence",
        )
        assertThat(definitions).doesNotContainKey("idx_transcript_segments_session_sequence")
    }
}
```

PostgreSQL may normalize explicit `ASC` out of `indexdef`; assert column order and `NULLS FIRST` as above instead of requiring the literal `ASC` token.

- [ ] **Step 2: Run the schema test and verify RED**

```bash
rtk ./gradlew test --tests 'com.heymoa.support.InitialSchemaIT'
```

Expected: FAIL because Folder tables remain, project index lacks the `id` tie-breaker, the session index uses `created_at`, and the transcript segment index is duplicated.

- [ ] **Step 3: Delete the unused Folder slice**

Delete all six production files listed above. The repository inspection performed while writing this plan found no Folder test or fixture; confirm that the six files are the only Kotlin references with:

```bash
rtk rg -n "Folder|folder" src/main/kotlin src/test/kotlin
```

Expected after deletion: no Kotlin hits. Do not introduce a replacement grouping abstraction or endpoint.

- [ ] **Step 4: Rewrite only the approved V1 tables and indexes**

Remove both `CREATE TABLE folders` and `CREATE TABLE folder_notes` blocks. Apply these exact index definitions:

```sql
CREATE INDEX idx_projects_workspace_created
  ON projects (workspace_id, created_at DESC, id DESC);

CREATE INDEX idx_notes_project_created
  ON notes (project_id, created_at DESC, id DESC);

CREATE INDEX idx_transcription_sessions_note_started
  ON transcription_sessions (note_id, started_at ASC NULLS FIRST, id ASC);

CREATE UNIQUE INDEX uk_transcription_sessions_note_open
  ON transcription_sessions (note_id)
  WHERE status IN ('READY', 'ACTIVE');
```

Keep the table-level unique constraint `uk_transcript_segments_session_sequence` and delete the redundant explicit `idx_transcript_segments_session_sequence`. Do not alter unrelated columns or constraints in this task; Task 3 owns transcription column and enum changes.

- [ ] **Step 5: Verify clean migration, JPA validation, and absence of Folder**

```bash
rtk ./gradlew test \
  --tests 'com.heymoa.support.InitialSchemaIT' \
  --tests 'com.heymoa.project.infra.persistence.*' \
  --tests 'com.heymoa.note.infra.persistence.*' \
  --tests 'com.heymoa.transcription.infra.persistence.*'
rtk rg -n "Folder|folder|folders|folder_notes" src/main src/test
```

Expected: tests PASS and the search has no hits.

- [ ] **Step 6: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/note src/main/resources/db/migration/V1__init.sql src/test/kotlin/com/heymoa/support
rtk git commit -m "refactor: remove unused folder schema"
```

---

### Task 3: Simplify the Domain, Database, and REST Session Contract

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSession.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptSegment.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSessionEndReason.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionService.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/dto/StartTranscriptionSessionCommand.kt`
- Modify temporarily: `src/main/kotlin/com/heymoa/transcription/application/dto/ActivatedTranscriptionSession.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/dto/PersistFinalTranscriptCommand.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptSegmentResult.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptSegmentProjection.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptQueryDaoImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionController.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/presentation/api/dto/StartTranscriptionSessionRequest.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/api/dto/TranscriptResponse.kt`
- Modify: `src/main/resources/db/migration/V1__init.sql`
- Modify: `src/test/kotlin/com/heymoa/transcription/domain/TranscriptionSessionTest.kt`
- Modify: `src/test/kotlin/com/heymoa/transcription/domain/TranscriptSegmentTest.kt`
- Modify: `src/test/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionServiceIT.kt`
- Modify: `src/test/kotlin/com/heymoa/transcription/application/PersistFinalTranscriptHandlerIT.kt`
- Modify temporarily: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionStreamHandler.kt`

**Interfaces:**
- Produces: `TranscriptionSession.create(noteId: String, readyExpiresAt: Instant)`
- Produces: `StartTranscriptionSessionCommand(userId: String, noteId: String)`
- Produces: non-null `startedAtMs: Long`, `endedAtMs: Long` through entity/result/projection/response
- Consumes: existing Note access and transcription repositories

- [ ] **Step 1: Rewrite the domain tests for fixed audio and non-null timestamps**

Use these exact test shapes:

```kotlin
private fun ready() = TranscriptionSession.create("0HZX2K7M9Q4AB", expiresAt)

it("오디오 선택값 없이 READY 세션을 생성한다") {
    val session = ready()
    session.noteId shouldBe "0HZX2K7M9Q4AB"
    session.status shouldBe TranscriptionSessionStatus.READY
}

it("확정 전사 구간의 시작과 종료 시각을 보존한다") {
    val segment = TranscriptSegment.create("0HZX2K7M9Q4AB", 1, " 안녕하세요 ", 0, 1_200)
    segment.text shouldBe "안녕하세요"
    segment.startedAtMs shouldBe 0
    segment.endedAtMs shouldBe 1_200
}

it("음수이거나 역전된 구간을 거부한다") {
    shouldThrow<IllegalArgumentException> {
        TranscriptSegment.create("0HZX2K7M9Q4AB", 1, "회의", -1, 10)
    }
    shouldThrow<IllegalArgumentException> {
        TranscriptSegment.create("0HZX2K7M9Q4AB", 1, "회의", 20, 10)
    }
}
```

- [ ] **Step 2: Run the focused domain tests and verify RED**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.domain.TranscriptionSessionTest' --tests 'com.heymoa.transcription.domain.TranscriptSegmentTest'
```

Expected: compilation/test failure because the current factories still require audio metadata and nullable timestamps.

- [ ] **Step 3: Simplify both entities and end reasons**

Implement these final signatures and invariants:

```kotlin
enum class TranscriptionSessionEndReason {
    READY_TIMEOUT,
    CLIENT_DISCONNECTED,
    CLIENT_PROTOCOL_ERROR,
    OPENAI_ERROR,
    INTERNAL_ERROR,
}

@Entity
@Table(name = "transcription_sessions")
class TranscriptionSession private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    @Column(nullable = false)
    val readyExpiresAt: Instant,
) : AuditableEntity() {
    companion object {
        fun create(noteId: String, readyExpiresAt: Instant): TranscriptionSession =
            TranscriptionSession(noteId, readyExpiresAt)
    }
}

class TranscriptSegment private constructor(
    val transcriptionSessionId: String,
    val sequence: Long,
    text: String,
    @Column(nullable = false) val startedAtMs: Long,
    @Column(nullable = false) val endedAtMs: Long,
) : AuditableEntity()
```

Retain the current ID/status/audit mappings and state methods in `TranscriptionSession`. Retain the ID/text mappings in `TranscriptSegment`, trim text once, and require `sequence > 0`, non-empty text, `startedAtMs >= 0`, and `endedAtMs >= startedAtMs` in its initializer.

Do not retain compatibility properties for MIME type, sample rate, or channels.

- [ ] **Step 4: Remove the REST request body and propagate non-null timestamp types**

Use the following command/controller contract:

```kotlin
data class StartTranscriptionSessionCommand(val userId: String, val noteId: String)

@PostMapping("/v1/notes/{noteId}/transcription-sessions")
fun start(
    @AuthenticationPrincipal principal: UserPrincipal,
    @PathVariable @Size(min = 13, max = 13) noteId: String,
): ResponseEntity<AppResponse<TranscriptionSessionResponse>> {
    val result = startService(StartTranscriptionSessionCommand(principal.userId, noteId))
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(AppResponse.success(TranscriptionSessionResponse.from(result)))
}
```

Change `PersistFinalTranscriptCommand`, `TranscriptSegmentResult`, `TranscriptSegmentProjection`, and `TranscriptResponse.TranscriptSegmentResponse` to `Long` timestamps. Until Task 5 removes the legacy STT path, let `ActivatedTranscriptionSession.from` return the fixed legacy `AudioFormat("audio/pcm", 24_000, 1)` so this commit remains buildable; do not expose that value through REST or DB.

For this transitional commit only, map the legacy STT failure branch to `OPENAI_ERROR` and the legacy archive failure branch to `INTERNAL_ERROR`. Task 5 deletes both branches and their dependencies; do not add old enum aliases to the domain.

- [ ] **Step 5: Replace the migration schema**

In `V1__init.sql`:

```sql
-- transcription_sessions: remove audio_mime_type, audio_sample_rate, audio_channels
CONSTRAINT ck_transcription_sessions_end_reason CHECK (
  end_reason IS NULL OR end_reason IN (
    'READY_TIMEOUT', 'CLIENT_DISCONNECTED', 'CLIENT_PROTOCOL_ERROR', 'OPENAI_ERROR', 'INTERNAL_ERROR'
  )
)

-- transcript_segments
started_at_ms BIGINT NOT NULL,
ended_at_ms   BIGINT NOT NULL,
CONSTRAINT ck_transcript_segments_started_at CHECK (started_at_ms >= 0),
CONSTRAINT ck_transcript_segments_ended_at CHECK (ended_at_ms >= 0),
CONSTRAINT ck_transcript_segments_range CHECK (ended_at_ms >= started_at_ms)
```

Retain the existing foreign keys, open-session partial unique index, and `(transcription_session_id, sequence)` unique constraint.

- [ ] **Step 6: Update service/integration fixtures and run the slice**

Construct sessions and commands only as follows:

```kotlin
TranscriptionSession.create(noteId, clock.instant().plusSeconds(60))
StartTranscriptionSessionCommand(userId, noteId)
PersistFinalTranscriptCommand(sessionId, 1, "확정 전사", 0, 1_000)
```

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.domain.*' --tests 'com.heymoa.transcription.application.StartTranscriptionSessionServiceIT' --tests 'com.heymoa.transcription.application.PersistFinalTranscriptHandlerIT' --tests 'com.heymoa.transcription.infra.persistence.*'
```

Expected: PASS and no Hibernate validation mismatch.

- [ ] **Step 7: Commit**

```bash
rtk git add src/main/kotlin/com/heymoa/transcription src/main/resources/db/migration/V1__init.sql src/test/kotlin/com/heymoa/transcription
rtk git commit -m "refactor: simplify transcription session contract"
```

---

### Task 4: Implement the Concrete OpenAI Realtime Adapter

**Files:**
- Modify: `build.gradle.kts`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/TranscriptionProperties.kt`
- Modify: `src/main/resources/application.yml`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/openai/OpenAiTranscriptionDelay.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionEvent.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionException.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeMessageCodec.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionConnection.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionClient.kt`
- Create: `src/test/kotlin/com/heymoa/support/openai/MockOpenAiRealtimeServer.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionClientTest.kt`

**Interfaces:**
- Produces: `OpenAiRealtimeTranscriptionClient.connect(onEvent): OpenAiRealtimeTranscriptionConnection`
- Produces: `appendAudio(audio: ByteArray)`, `commit()`, `close()`
- Produces: provider-specific `AudioCommitted`, `Delta`, `Completed`, `Failed`, `Error`, `Closed` callbacks
- Consumes: `TranscriptionProperties.openai`, Jackson `ObjectMapper`, Java 21 `HttpClient.WebSocket`

- [ ] **Step 1: Add only the test WebSocket dependency and OpenAI properties**

```kotlin
val mockWebServerVersion = "4.12.0"
testImplementation("com.squareup.okhttp3:mockwebserver:$mockWebServerVersion")
```

```kotlin
enum class OpenAiTranscriptionDelay { MINIMAL, LOW, MEDIUM, HIGH, XHIGH }

data class TranscriptionProperties(
    val readyTimeout: Duration,
    val websocket: WebSocketProperties,
    val openai: OpenAiProperties,
) {
    data class OpenAiProperties(
        val apiKey: String,
        val endpoint: URI,
        val delay: OpenAiTranscriptionDelay,
        val connectTimeout: Duration,
        val finalDrainTimeout: Duration,
        val maxCommitAudioDuration: Duration,
    )
}
```

```yaml
transcription:
  openai:
    api-key: ${OPENAI_API_KEY:}
    endpoint: ${OPENAI_REALTIME_ENDPOINT:wss://api.openai.com/v1/realtime}
    delay: low
    connect-timeout: 5s
    final-drain-timeout: 10s
    max-commit-audio-duration: 15s
```

The API key may be empty while the application is idle; `connect` must reject an empty key without logging it.

- [ ] **Step 2: Write adapter contract tests against a local WebSocket**

The test server must capture request headers and text frames and be able to send arbitrary JSON/close codes. Cover these exact cases:

```kotlin
it("Bearer 인증과 한국어 PCM session update를 보낸다")
it("PCM을 Base64 append하고 수동 commit한다")
it("commit item과 delta 및 completed를 파싱한다")
it("failed와 일반 error를 terminal event로 파싱한다")
it("알 수 없는 non-terminal event는 무시한다")
it("사용 이벤트의 필수 필드가 없으면 protocol failure로 종료한다")
it("session updated가 오지 않으면 오 초 내 연결을 실패시킨다")
it("비정상 close를 Closed event로 전달한다")
```

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionClientTest'
```

Expected: RED because no concrete OpenAI adapter exists.

- [ ] **Step 3: Define the exact provider event model**

```kotlin
sealed interface OpenAiRealtimeTranscriptionEvent {
    data object SessionCreated : OpenAiRealtimeTranscriptionEvent
    data object SessionUpdated : OpenAiRealtimeTranscriptionEvent
    data class AudioCommitted(val itemId: String) : OpenAiRealtimeTranscriptionEvent
    data class Delta(val itemId: String, val delta: String) : OpenAiRealtimeTranscriptionEvent
    data class Completed(val itemId: String, val transcript: String) : OpenAiRealtimeTranscriptionEvent
    data class Failed(val itemId: String?, val eventId: String?, val code: String?, val message: String) :
        OpenAiRealtimeTranscriptionEvent
    data class Error(val eventId: String?, val code: String?, val message: String) :
        OpenAiRealtimeTranscriptionEvent
    data class Closed(val statusCode: Int, val reason: String) : OpenAiRealtimeTranscriptionEvent
}

sealed class OpenAiRealtimeTranscriptionException(message: String, cause: Throwable? = null) :
    RuntimeException(message, cause) {
    class Connection(message: String, cause: Throwable? = null) :
        OpenAiRealtimeTranscriptionException(message, cause)
    class Protocol(message: String, cause: Throwable? = null) :
        OpenAiRealtimeTranscriptionException(message, cause)
}
```

Do not add `retryable`, provider aliases, or a generic STT event supertype.

- [ ] **Step 4: Implement exact outbound JSON in the codec**

`session.update` must serialize to this shape, with delay from configuration:

```json
{
  "type": "session.update",
  "session": {
    "type": "transcription",
    "audio": {
      "input": {
        "format": {"type": "audio/pcm", "rate": 24000},
        "transcription": {
          "model": "gpt-realtime-whisper",
          "language": "ko",
          "delay": "low"
        },
        "turn_detection": null
      }
    }
  }
}
```

`appendAudio` and `commit` must serialize exactly:

```json
{"type":"input_audio_buffer.append","audio":"<base64-pcm16>"}
{"type":"input_audio_buffer.commit"}
```

The codec parses only the event types listed in the approved design. For known types, missing `item_id`, `delta`, `transcript`, or error message is a protocol exception. Unknown ordinary lifecycle types return `null` and are debug logged by type only; an unknown type whose name ends in `.failed` or `error` is treated as a protocol failure rather than ignored.

- [ ] **Step 5: Implement Java 21 WebSocket connection and readiness**

Use these public signatures:

```kotlin
@Component
class OpenAiRealtimeTranscriptionClient(
    private val objectMapper: ObjectMapper,
    private val properties: TranscriptionProperties,
) {
    fun connect(
        onEvent: (OpenAiRealtimeTranscriptionEvent) -> Unit,
    ): OpenAiRealtimeTranscriptionConnection
}

class OpenAiRealtimeTranscriptionConnection internal constructor(
    private val webSocket: WebSocket,
    private val codec: OpenAiRealtimeMessageCodec,
) {
    fun appendAudio(audio: ByteArray)
    fun commit()
    fun close()
}
```

Build the WebSocket with `Authorization: Bearer <api key>`, send `session.update` after `onOpen`, and return only after `session.updated` arrives within `connectTimeout`. Aggregate fragmented text frames before decoding, request the next frame after each callback, reject binary upstream frames, and use normal close code 1000 in `close()`. Do not retry a connection or append.

- [ ] **Step 6: Run adapter tests and inspect secrets/logs**

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionClientTest'
rtk rg -n "apiKey|Authorization|transcript" src/main/kotlin/com/heymoa/transcription/infra/openai
```

Expected: tests PASS; the search shows header construction and field parsing but no API key or full transcript logging statement.

- [ ] **Step 7: Commit**

```bash
rtk git add build.gradle.kts src/main/resources/application.yml src/main/kotlin/com/heymoa/transcription/infra src/test/kotlin/com/heymoa/support/openai src/test/kotlin/com/heymoa/transcription/infra/openai
rtk git commit -m "feat: add OpenAI realtime transcription adapter"
```

---

### Task 5: Replace Stream Orchestration and Delete Speculative Abstractions

**Files:**
- Rename: `src/main/kotlin/com/heymoa/transcription/application/PersistFinalTranscriptHandler.kt` -> `PersistTranscriptSegmentHandler.kt`
- Rename: `src/main/kotlin/com/heymoa/transcription/application/dto/PersistFinalTranscriptCommand.kt` -> `PersistTranscriptSegmentCommand.kt`
- Rewrite: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionStreamHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionSessionLifecycleHandler.kt`
- Rewrite: `src/main/kotlin/com/heymoa/transcription/application/dto/ActivatedTranscriptionSession.kt`
- Rewrite: `src/main/kotlin/com/heymoa/transcription/application/dto/TranscriptionStreamEvent.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/StreamingSttClient.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/StreamingSttConnection.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/StreamingSttEvent.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/AudioArchive.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/AudioArchiveSink.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/application/dto/AudioFormat.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/infra/stt/fake/FakeStreamingSttClient.kt`
- Delete: `src/main/kotlin/com/heymoa/transcription/infra/audio/fake/FakeAudioArchive.kt`
- Delete: corresponding Fake tests
- Create: `src/main/kotlin/com/heymoa/transcription/infra/TranscriptionMetrics.kt`
- Rewrite: `src/test/kotlin/com/heymoa/transcription/application/TranscriptionStreamHandlerTest.kt`
- Rename/update: `src/test/kotlin/com/heymoa/transcription/application/PersistFinalTranscriptHandlerIT.kt` -> `PersistTranscriptSegmentHandlerIT.kt`

**Interfaces:**
- Produces: `connect`, `receiveAudio`, `commit`, `stop`, `disconnect`, `clientProtocolError`
- Consumes: Task 4 concrete OpenAI client/connection/events and Task 3 transactional lifecycle/persistence Handlers
- Produces: ordered `Connected`, `Partial`, `Final`, `Completed`, `Error` application events

- [ ] **Step 1: Write focused runtime tests before replacing the handler**

Cover these behaviors with MockK concrete OpenAI classes and an event/order log:

```kotlin
it("OpenAI 준비와 DB 활성화 뒤 connected를 보낸다")
it("delta를 utterance별 누적 snapshot partial로 보낸다")
it("final은 DB 저장 반환 뒤에만 보낸다")
it("서로 다른 item의 completed 역순을 sequence 순으로 보낸다")
it("동일 item의 중복 completed를 무시한다")
it("빈 completed는 저장하거나 final로 보내지 않는다")
it("browser commit은 빈 buffer에서 OpenAI commit을 보내지 않는다")
it("십오 초 PCM 경계에서 큰 frame을 나누고 강제 commit한다")
it("홀수 byte와 빈 frame을 client protocol error로 중단한다")
it("stop은 남은 buffer commit과 drain 뒤 session을 완료한다")
it("stop drain timeout은 OPENAI_ERROR로 중단한다")
it("disconnect는 OpenAI를 닫고 CLIENT_DISCONNECTED로 중단한다")
it("OpenAI failed와 error 및 비정상 close를 OPENAI_ERROR로 중단한다")
it("DB 저장 실패는 final 없이 INTERNAL_ERROR로 중단한다")
it("같은 session의 두 번째 connection을 거부한다")
```

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.application.TranscriptionStreamHandlerTest'
```

Expected: RED because the legacy Handler has archive/provider-neutral dependencies and no commit correlation.

- [ ] **Step 2: Split authorization from activation without holding a network transaction**

Use this lifecycle API:

```kotlin
@Transactional(readOnly = true)
fun requireConnectable(userId: String, sessionId: String) {
    val session = sessionRepository.findById(sessionId)
        ?: throw TranscriptionSessionNotFoundException()
    noteAccessHandler.requireNoteMember(userId, session.noteId)
    if (session.status != TranscriptionSessionStatus.READY) {
        throw TranscriptionSessionNotActiveException()
    }
}

@Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
fun activate(userId: String, sessionId: String): ActivatedTranscriptionSession {
    val session = sessionRepository.findByIdForUpdate(sessionId)
        ?: throw TranscriptionSessionNotFoundException()
    noteAccessHandler.requireNoteMember(userId, session.noteId)
    val now = clock.instant()
    if (!session.readyExpiresAt.isAfter(now)) {
        session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
        throw TranscriptionSessionNotActiveException()
    }
    if (session.status != TranscriptionSessionStatus.READY) {
        throw TranscriptionSessionNotActiveException()
    }
    session.activate(now)
    return ActivatedTranscriptionSession(requireNotNull(session.id))
}

data class ActivatedTranscriptionSession(val sessionId: String)
```

`TranscriptionStreamHandler.connect` order is: reserve local context -> `requireConnectable` -> OpenAI connect and wait for `session.updated` -> `activate` -> emit connected. If OpenAI preparation fails after access validation, interrupt as `OPENAI_ERROR`, emit `OPENAI_CONNECTION_FAILED`, and release the context.

- [ ] **Step 3: Rename the persistence boundary and make timestamps non-null**

```kotlin
data class PersistTranscriptSegmentCommand(
    val sessionId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)

@Component
class PersistTranscriptSegmentHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) {
    @Transactional
    operator fun invoke(command: PersistTranscriptSegmentCommand): TranscriptSegmentResult
}
```

Update all imports, tests, and spies to the new names. Do not keep typealiases for the deleted names.

- [ ] **Step 4: Define browser-facing application events**

```kotlin
sealed interface TranscriptionStreamEvent {
    data class Connected(val sessionId: String) : TranscriptionStreamEvent
    data class Partial(val utteranceId: String, val text: String) : TranscriptionStreamEvent
    data class Final(
        val segmentId: String,
        val utteranceId: String,
        val sequence: Long,
        val text: String,
        val startedAtMs: Long,
        val endedAtMs: Long,
    ) : TranscriptionStreamEvent
    data class Completed(val sessionId: String) : TranscriptionStreamEvent
    data class Error(val code: Code, val message: String) : TranscriptionStreamEvent

    enum class Code {
        INVALID_CLIENT_MESSAGE,
        INVALID_AUDIO_FRAME,
        OPENAI_CONNECTION_FAILED,
        OPENAI_TRANSCRIPTION_FAILED,
        INTERNAL_ERROR,
    }
}
```

Client messages must use stable Korean messages from the approved design; never forward exception/OpenAI message text directly.

- [ ] **Step 5: Implement PCM commit and item correlation state**

Each `RuntimeContext` owns these exact concepts:

```kotlin
private data class CommitBoundary(
    val sequence: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
)

private data class Utterance(
    val utteranceId: String,
    val boundary: CommitBoundary,
    val partial: StringBuilder = StringBuilder(),
    var completed: Boolean = false,
)

private class RuntimeContext(
    val sessionId: String,
    val emit: (TranscriptionStreamEvent) -> Unit,
) {
    val lock = ReentrantLock()
    val drained = lock.newCondition()
    val pendingCommits = ArrayDeque<CommitBoundary>()
    val utterancesByItemId = mutableMapOf<String, Utterance>()
    val finalsBySequence = sortedMapOf<Long, TranscriptionStreamEvent.Final>()
    var totalAudioBytes = 0L
    var uncommittedAudioBytes = 0L
    var nextSequence = 1L
    var nextEmitSequence = 1L
    var closing = false
    var connection: OpenAiRealtimeTranscriptionConnection? = null
}
```

Use `48 bytes/ms` (`24_000 samples/s * 2 bytes / 1_000`) for timestamps. Split a large frame so no commit contains more than `maxCommitAudioDuration`; at 15 seconds the threshold is exactly `720_000` bytes. Enqueue the `CommitBoundary` while holding the lock before calling OpenAI `commit()`, so an immediate callback cannot outrun local correlation.

On `AudioCommitted(itemId)`, bind the oldest pending boundary and generate `utteranceId` with `TSID.Factory.getTsid().toString()`. On `Delta`, append and emit the accumulated snapshot. On `Completed`, trim the final transcript, persist non-empty text, buffer its final event by sequence, and emit consecutive ready sequences only. Mark empty completion done without persistence.

- [ ] **Step 6: Implement stop, failure, and metrics without lock starvation**

`stop` must set `closing` and commit remaining audio under the session lock, release the lock, then await the condition up to `finalDrainTimeout`; callbacks need the same lock to complete the drain. Success closes OpenAI, completes DB state, emits completed, and removes context. Timeout/failure closes OpenAI, interrupts DB state once, emits one error, and removes context.

Create `TranscriptionMetrics` around `MeterRegistry` with counters/timers for:

```text
transcription.openai.connect.success
transcription.openai.connect.failure
transcription.session.completed
transcription.session.interrupted (reason tag)
transcription.session.duration
transcription.commit
transcription.transcript.empty
transcription.transcript.failed
transcription.stop.drain.timeout
transcription.audio.bytes
transcription.audio.estimated_cost_usd
transcription.openai.ready
transcription.partial.first
transcription.completed.latency
```

Calculate the estimate from PCM duration at the design's current USD 0.017/minute rate, and keep the rate as one named constant beside the metric calculation so operations can update it after checking the official price. Metric tags may contain end reason but not session ID, item ID, transcript, user ID, or error message. Structured logs may contain session/item/event IDs and sequence but no audio or transcript text.

- [ ] **Step 7: Delete obsolete types and tests, then run the focused suite**

Delete every generic STT/archive type and Fake listed in this Task. Verify no source references remain:

```bash
rtk rg -n "StreamingStt|AudioArchive|AudioFormat|FakeStreamingStt|FakeAudioArchive|segmentKey|STT_FAILURE|AUDIO_ARCHIVE_FAILURE" src
rtk ./gradlew test --tests 'com.heymoa.transcription.application.TranscriptionStreamHandlerTest' --tests 'com.heymoa.transcription.application.TranscriptionSessionLifecycleHandlerTest' --tests 'com.heymoa.transcription.application.PersistTranscriptSegmentHandlerIT'
```

Expected: the search has no hits and all focused tests PASS.

- [ ] **Step 8: Commit**

```bash
rtk git add -A src/main/kotlin/com/heymoa/transcription src/test/kotlin/com/heymoa/transcription
rtk git commit -m "refactor: specialize realtime stream for OpenAI"
```

---

### Task 6: Align the Raw WebSocket Presentation Contract

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionClientMessage.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionClientMessageType.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionServerMessage.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/presentation/ws/dto/TranscriptionErrorCode.kt`
- Modify: `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandlerTest.kt`

**Interfaces:**
- Produces: binary PCM, `{type:"commit"}`, `{type:"stop"}` inbound contract
- Produces: connected/partial/final/completed/error JSON and 1000/1008/1011 close behavior
- Consumes: Task 5 stream Handler/events and existing authenticated `UserPrincipal`

- [ ] **Step 1: Rewrite the handler tests for commands, errors, and close status**

```kotlin
it("commit command를 stream Handler에 전달한다")
it("stop command는 completed 이후 정상 종료한다")
it("잘못된 JSON은 INVALID_CLIENT_MESSAGE를 보내고 1008로 닫는다")
it("빈 frame과 홀수 byte frame은 INVALID_AUDIO_FRAME과 1008로 닫는다")
it("OpenAI 오류 event를 보낸 뒤 1011로 닫는다")
it("비정상 transport close는 disconnect를 한 번만 호출한다")
```

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerTest'
```

Expected: RED because current DTO has only STOP, `segmentKey`, and lowercase legacy error codes.

- [ ] **Step 2: Implement exact client/server DTOs**

```kotlin
enum class TranscriptionClientMessageType(@get:JsonValue val value: String) {
    COMMIT("commit"),
    STOP("stop"),
}

enum class TranscriptionErrorCode {
    INVALID_CLIENT_MESSAGE,
    INVALID_AUDIO_FRAME,
    OPENAI_CONNECTION_FAILED,
    OPENAI_TRANSCRIPTION_FAILED,
    INTERNAL_ERROR,
}

data class TranscriptionServerMessage(
    val type: TranscriptionServerMessageType,
    val sessionId: String? = null,
    val segmentId: String? = null,
    val utteranceId: String? = null,
    val sequence: Long? = null,
    val text: String? = null,
    val startedAtMs: Long? = null,
    val endedAtMs: Long? = null,
    val code: TranscriptionErrorCode? = null,
    val message: String? = null,
)
```

Keep `type` values lowercase. Error `code` values serialize as uppercase enum names. Conditional server fields remain nullable in the Kotlin envelope but AsyncAPI marks the required fields per message variant.

- [ ] **Step 3: Make terminal event sending own the close code**

In the emitter installed by `afterConnectionEstablished`:

```kotlin
val message = TranscriptionServerMessage.from(event)
outbound.sendMessage(TextMessage(objectMapper.writeValueAsString(message)))
when (event) {
    is TranscriptionStreamEvent.Completed -> closeOnce(connection, CloseStatus.NORMAL)
    is TranscriptionStreamEvent.Error -> {
        val status = when (event.code) {
            TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE,
            TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
            -> CloseStatus.POLICY_VIOLATION
            else -> CloseStatus.SERVER_ERROR
        }
        closeOnce(connection, status)
    }
    else -> Unit
}
```

`handleTextMessage` delegates COMMIT/STOP and does not immediately close after STOP; the stream Handler closes only after final drain and completed. JSON parse/enum failure calls `clientProtocolError`. The `terminal` atomic guard prevents `afterConnectionClosed` from converting normal completion into CLIENT_DISCONNECTED.

- [ ] **Step 4: Run and commit**

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerTest'
rtk git add src/main/kotlin/com/heymoa/transcription/presentation/ws src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandlerTest.kt
rtk git commit -m "feat: define realtime transcription websocket protocol"
```

Expected: PASS.

---

### Task 7: Add AsyncAPI 3 Contract and Executable Documentation Tests

**Files:**
- Create: `asyncapi.yml`
- Create: `src/test/kotlin/com/heymoa/support/docs/asyncapi/AsyncApiContract.kt`
- Create: `src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md`
- Create: `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketDocsTest.kt`
- Modify: `src/test/kotlin/com/heymoa/support/docs/AGENTS.md`
- Modify: `AGENTS.md`

**Interfaces:**
- Produces: source-controlled Browser-Heymoa AsyncAPI 3.0 contract
- Produces: test helper that validates actual JSON payloads/examples against selected message payload schemas
- Consumes: Task 6 DTO serialization and `TranscriptionProperties.websocket` limits

- [ ] **Step 1: Write the AsyncAPI document with channel, security, and operations**

The document must begin with:

```yaml
asyncapi: 3.0.0
info:
  title: Heymoa Realtime Transcription API
  version: 1.0.0
  description: Raw WebSocket contract for one browser producer/consumer per transcription session.
defaultContentType: application/json
servers:
  production:
    host: api.heymoa.com
    protocol: wss
    security:
      - $ref: '#/components/securitySchemes/accessCookie'
channels:
  transcriptionSession:
    address: /ws/transcription-sessions/{sessionId}
    parameters:
      sessionId:
        description: 13-character transcription session TSID.
```

Define channel messages named `PcmAudio`, `CommitCommand`, `StopCommand`, `ConnectedEvent`, `PartialEvent`, `FinalEvent`, `CompletedEvent`, and `ErrorEvent`. Define server-perspective operations: receive audio/commands and send events. Add descriptions for:

- access-token HttpOnly cookie and allowed Origin handshake requirement
- PCM16 24 kHz mono little-endian binary format
- even, non-empty frames and maximum 1 MiB frame
- partial snapshot replacement by `utteranceId`
- final persistence-before-send and sequence ordering
- READY 1 minute, OpenAI ready 5 seconds, stop drain 10 seconds, forced commit 15 seconds
- close codes 1000, 1008, 1011

Every JSON payload schema uses `additionalProperties: false`, explicit `required`, enum/type/format/minimum, and an example. Use TSID pattern `^[0-9A-HJKMNP-TV-Z]{13}$` and examples from `DocsFixtures`.

- [ ] **Step 2: Add a small AsyncAPI contract test helper**

`AsyncApiContract` loads the root `asyncapi.yml` through Jackson YAML and exposes:

```kotlin
class AsyncApiContract private constructor(private val root: JsonNode) {
    fun messageExample(messageName: String): JsonNode
    fun assertJsonMessage(messageName: String, payload: String)
    fun assertBinaryFrame(frame: ByteArray, maxBytes: Int)

    companion object {
        fun load(path: Path = Path.of("asyncapi.yml")): AsyncApiContract
    }
}
```

`assertJsonMessage` resolves the named component message payload and validates required fields, disallowed extras, primitive types, enum values, regex patterns, and numeric minimums. This helper is deliberately limited to the schema features used by this document; the official AsyncAPI CLI remains responsible for full document validation. `assertBinaryFrame` requires non-empty, even byte length and `size <= maxBytes`.

- [ ] **Step 3: Validate every actual serialized message and example**

In `TranscriptionWebSocketDocsTest`, serialize these exact DTO values with the production `ObjectMapper` and call `assertJsonMessage`:

```kotlin
TranscriptionClientMessage(COMMIT)
TranscriptionClientMessage(STOP)
TranscriptionServerMessage(CONNECTED, sessionId = DocsFixtures.SESSION_ID)
TranscriptionServerMessage(PARTIAL, utteranceId = DocsFixtures.SEGMENT_ID, text = "오늘 회의에서는")
TranscriptionServerMessage(
    FINAL,
    segmentId = DocsFixtures.SEGMENT_ID,
    utteranceId = DocsFixtures.NOTE_ID,
    sequence = 1,
    text = "오늘 회의에서는 출시 일정을 논의했습니다.",
    startedAtMs = 0,
    endedAtMs = 8_230,
)
TranscriptionServerMessage(COMPLETED, sessionId = DocsFixtures.SESSION_ID)
TranscriptionServerMessage(
    ERROR,
    code = TranscriptionErrorCode.OPENAI_TRANSCRIPTION_FAILED,
    message = "전사 처리에 실패했습니다.",
)
```

Also iterate every document example through its schema; assert odd/empty/over-1-MiB binary frames fail and a two-byte frame passes.

- [ ] **Step 4: Update durable agent guidance**

Replace the stale root `AGENTS.md` Swagger/springdoc section with these rules:

```text
- REST OpenAPI는 Spring REST Docs + restdocs-api-spec으로 생성한다.
- REST 문서 테스트는 XxxControllerDocsTest이며 support/docs 지침을 따른다.
- raw WebSocket 계약은 저장소 루트 asyncapi.yml의 AsyncAPI 3.0 문서가 기준이다.
- WebSocket 문서 테스트는 XxxWebSocketDocsTest이며 support/docs/asyncapi 지침을 따른다.
- Swagger/springdoc annotation과 Swagger UI를 추가하지 않는다.
```

Add `support/docs/asyncapi/AGENTS.md` with the fixed message naming, required/nullable/example/enum/pattern/range, binary PCM, close-code, CLI validation, and actual DTO serialization rules. Update the parent docs guide's support map to point to it.

- [ ] **Step 5: Run Kotlin and official AsyncAPI validation**

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketDocsTest'
rtk npx --yes @asyncapi/cli validate asyncapi.yml
```

Expected: test PASS and CLI reports the document valid with no errors.

- [ ] **Step 6: Commit**

```bash
rtk git add AGENTS.md asyncapi.yml src/test/kotlin/com/heymoa/support/docs src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketDocsTest.kt
rtk git commit -m "docs: add realtime transcription AsyncAPI contract"
```

---

### Task 8: Regenerate the REST OpenAPI Contract

**Files:**
- Modify: `src/test/kotlin/com/heymoa/transcription/presentation/api/TranscriptionSessionControllerDocsTest.kt`
- Modify: `src/test/kotlin/com/heymoa/transcription/presentation/api/TranscriptControllerDocsTest.kt`
- Modify only if a shared example is missing: `src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt`
- Do not add: generated `build/api-spec/openapi3.yml`

**Interfaces:**
- Produces: bodyless POST session operation and non-null transcript timestamp schemas in generated OpenAPI
- Consumes: Task 3 REST controller/DTO and existing REST Docs support

- [ ] **Step 1: Update the create-session success test to send no body**

```kotlin
every {
    startService(StartTranscriptionSessionCommand(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID))
} returns readySession()

mockMvc.perform(
    post("/v1/notes/{noteId}/transcription-sessions", DocsFixtures.NOTE_ID)
        .accept(MediaType.APPLICATION_JSON),
)
    .andExpect(status().isCreated)
    .andDo(
        document(
            identifier = "startTranscriptionSession_Success",
            resourceDetails = transcriptionSessionResource("TranscriptionSessionResponse"),
            snippets = arrayOf(
                pathParameters(noteIdParameter()),
                responseFields(*sessionResponseFields().toTypedArray()),
            ),
        ),
    )
```

Delete audio request validation tests and request field descriptors; keep path validation, authentication normalization, active session conflict, and reachable not-found exceptions.

- [ ] **Step 2: Mark transcript times required and non-null**

Use int64 fields with minimum zero:

```kotlin
docsField("data.segments[].startedAtMs", "세션 시작 기준 PCM 구간 시작 밀리초", example = 0, format = "int64", minimum = 0)
docsField("data.segments[].endedAtMs", "세션 시작 기준 PCM 구간 종료 밀리초", example = 1_200, format = "int64", minimum = 0)
```

Do not set `optional` or `nullable` for either field. Keep enum examples for session status/end reason and update end reason values to the new five-value set.

- [ ] **Step 3: Run docs tests and generate OpenAPI**

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.api.*DocsTest' openapi3
rtk rg -n -C 8 "transcription-sessions|startedAtMs|OPENAI_ERROR" build/api-spec/openapi3.yml
```

Expected: POST has no `requestBody`; both timestamp fields are required non-null int64 with minimum 0; new end reasons appear; security and 401 are normalized.

- [ ] **Step 4: Commit source tests only**

```bash
rtk git add src/test/kotlin/com/heymoa/transcription/presentation/api src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt
rtk git commit -m "docs: update transcription REST contract"
```

If `DocsFixtures.kt` did not change, omit it from staging. Never stage `build/`.

---

### Task 9: Recover Orphaned Sessions on Single-Server Startup

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/application/TranscriptionSessionRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/infra/persistence/TranscriptionSessionRepositoryImpl.kt`
- Create: `src/main/kotlin/com/heymoa/transcription/application/RecoverTranscriptionSessionsHandler.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/application/RecoverTranscriptionSessionsHandlerIT.kt`

**Interfaces:**
- Produces: startup conversion of leftover READY/ACTIVE to `INTERRUPTED/INTERNAL_ERROR`
- Consumes: repository locking and injected `Clock`

- [ ] **Step 1: Write the recovery integration test**

```kotlin
@Test
fun `서버 시작 복구는 남은 READY와 ACTIVE를 내부 오류로 중단한다`() {
    val ready = saveSession(active = false)
    val active = saveSession(active = true, anotherNote = true)
    val completed = saveCompletedSession(anotherNote = true)

    handler.run(DefaultApplicationArguments())

    assertInterrupted(ready.id, TranscriptionSessionEndReason.INTERNAL_ERROR)
    assertInterrupted(active.id, TranscriptionSessionEndReason.INTERNAL_ERROR)
    assertThat(find(completed.id).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
}
```

Run:

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.application.RecoverTranscriptionSessionsHandlerIT'
```

Expected: RED because no bulk open-session lookup or startup runner exists.

- [ ] **Step 2: Add the locked repository query and runner**

```kotlin
interface TranscriptionSessionRepository {
    fun findAllOpenForUpdate(): List<TranscriptionSession>
}

@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select s from TranscriptionSession s where s.status in :statuses")
fun findAllByStatusInForUpdate(statuses: Collection<TranscriptionSessionStatus>): List<TranscriptionSession>

@Component
class RecoverTranscriptionSessionsHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        val now = clock.instant()
        sessionRepository.findAllOpenForUpdate().forEach {
            it.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, now)
        }
    }
}
```

The repository implementation supplies exactly READY and ACTIVE. Do not add instance IDs, leases, heartbeat columns, or scheduled cleanup.

- [ ] **Step 3: Run and commit**

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.application.RecoverTranscriptionSessionsHandlerIT'
rtk git add src/main/kotlin/com/heymoa/transcription/application src/main/kotlin/com/heymoa/transcription/infra/persistence src/test/kotlin/com/heymoa/transcription/application/RecoverTranscriptionSessionsHandlerIT.kt
rtk git commit -m "feat: recover orphaned transcription sessions"
```

Expected: PASS.

---

### Task 10: Prove the Real Boundaries with E2E and an Opt-in Smoke Test

**Files:**
- Modify: `src/test/kotlin/com/heymoa/support/openai/MockOpenAiRealtimeServer.kt`
- Rewrite: `src/test/kotlin/com/heymoa/transcription/presentation/ws/TranscriptionWebSocketHandlerE2eTest.kt`
- Create: `src/test/kotlin/com/heymoa/transcription/infra/openai/OpenAiRealtimeTranscriptionSmokeTest.kt`
- Modify: `build.gradle.kts`
- Modify only for test endpoint/key: `src/test/resources/application-test.yml`

**Interfaces:**
- Produces: external-API-free E2E through Spring Security, REST, raw WS, concrete OpenAI adapter, PostgreSQL
- Produces: manually invoked real OpenAI protocol smoke test
- Consumes: all previous tasks

- [ ] **Step 1: Make the mock upstream script exact OpenAI events**

The test server must:

1. accept the Java client WebSocket upgrade and record Authorization;
2. send `session.created`;
3. receive `session.update` and send `session.updated`;
4. record Base64 append frames;
5. for each commit send `input_audio_buffer.committed` with a deterministic item ID;
6. optionally send delta/completed in configured order, failed/error, delayed completion, or abnormal close.

Expose test methods such as:

```kotlin
fun enqueueTranscript(itemId: String, deltas: List<String>, transcript: String)
fun enqueueFailure(itemId: String, code: String, message: String)
fun enqueueAbnormalClose(code: Int = 1011)
fun receivedMessages(): List<JsonNode>
```

Use this real server instead of a Spring-profile Fake or a mocked OpenAI client bean.

- [ ] **Step 2: Rewrite the happy-path E2E**

```kotlin
@Test
fun `PCM을 commit하면 partial과 저장된 final을 받고 정상 완료한다`() {
    val fixture = saveFixture()
    val token = accessToken(fixture.user)
    val sessionId = createSession(fixture.note, token)
    mockOpenAi.enqueueTranscript("item-1", listOf("오늘 ", "회의"), "오늘 회의")
    val socket = connect(sessionId, token, ALLOWED_ORIGIN)
    try {
        assertThat(awaitType(socket, "connected")["sessionId"].asText()).isEqualTo(sessionId)
        socket.session.sendMessage(BinaryMessage(byteArrayOf(0, 0, 1, 0)))
        socket.session.sendMessage(TextMessage("""{"type":"commit"}"""))
        assertThat(awaitType(socket, "partial")["text"].asText()).isEqualTo("오늘 회의")
        val final = awaitType(socket, "final")
        assertThat(segmentJpaRepository.existsById(final["segmentId"].asText())).isTrue()
        assertThat(final["startedAtMs"].asLong()).isZero()

        socket.session.sendMessage(TextMessage("""{"type":"stop"}"""))
        assertThat(awaitType(socket, "completed")["sessionId"].asText()).isEqualTo(sessionId)
        assertThat(socket.closed.get(3, TimeUnit.SECONDS)).isEqualTo(CloseStatus.NORMAL)
        awaitStatus(sessionId, token, "COMPLETED", null)
        assertTranscript(sessionId, fixture.note, token, "오늘 회의")
    } finally {
        if (socket.session.isOpen) socket.session.close()
    }
}
```

Configure the concrete client endpoint/API key through test properties pointing at `MockOpenAiRealtimeServer`; do not replace the bean.

- [ ] **Step 3: Add only boundary-worthy E2E scenarios**

```kotlin
@Test fun `인증 쿠키가 없으면 handshake를 거부한다`()
@Test fun `허용되지 않은 Origin은 handshake를 거부한다`()
@Test fun `다른 워크스페이스 사용자는 session 연결을 거부당한다`()
@Test fun `같은 session의 두 번째 socket은 거부된다`()
@Test fun `잘못된 frame과 command는 오류 후 1008로 종료한다`()
@Test fun `브라우저 disconnect는 저장된 final을 유지하고 세션을 중단한다`()
@Test fun `OpenAI failure는 오류 후 1011로 종료하고 세션을 중단한다`()
@Test fun `완료한 노트는 새 session으로 다시 전사할 수 있다`()
```

Do not repeat out-of-order, duplicate completion, empty transcript, 15-second splitting, and drain timeout here; Task 5 unit tests own those branches.

- [ ] **Step 4: Run the E2E class and eliminate leaked sockets**

```bash
rtk ./gradlew test --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerE2eTest'
```

Expected: PASS with each browser/upstream socket closed in `finally`, no three-second polling timeout, and PostgreSQL state matching terminal events.

- [ ] **Step 5: Add a tagged real-API smoke test and Gradle task**

The smoke test reads `OPENAI_API_KEY` and `OPENAI_STT_SMOKE_PCM_PATH`, verifies the PCM file is non-empty/even and reasonably short, connects the concrete client, appends chunks, commits, and awaits at least one non-empty delta plus completed event. It does not assert exact Korean text.

```kotlin
@Tag("openai-smoke")
class OpenAiRealtimeTranscriptionSmokeTest {
    @Test
    fun `실제 OpenAI가 짧은 한국어 PCM을 전사한다`() {
        val apiKey = requireNotNull(System.getenv("OPENAI_API_KEY"))
        val pcmPath = Path.of(requireNotNull(System.getenv("OPENAI_STT_SMOKE_PCM_PATH")))
        val audio = Files.readAllBytes(pcmPath)
        require(audio.isNotEmpty() && audio.size % 2 == 0)
        require(audio.size <= 48_000 * 30) { "smoke PCM은 삼십 초 이하여야 합니다." }
        val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
        val properties = smokeProperties(apiKey)
        val connection = OpenAiRealtimeTranscriptionClient(jacksonObjectMapper(), properties).connect(events::add)
        try {
            audio.asList().chunked(9_600).forEach { chunk ->
                connection.appendAudio(chunk.toByteArray())
            }
            connection.commit()
            assertThat(awaitEvent<OpenAiRealtimeTranscriptionEvent.Delta>(events).delta).isNotBlank()
            assertThat(awaitEvent<OpenAiRealtimeTranscriptionEvent.Completed>(events).transcript).isNotBlank()
        } finally {
            connection.close()
        }
    }
}
```

`smokeProperties(apiKey)` uses the production endpoint, LOW delay, 5-second connect timeout, 10-second drain timeout, 15-second commit duration, and the existing WebSocket limits. `awaitEvent` polls for at most 20 seconds and fails on `Failed`, `Error`, or abnormal `Closed` before the requested event.

```kotlin
tasks.withType<Test> {
    useJUnitPlatform { excludeTags("openai-smoke") }
}

tasks.register<Test>("openAiSmokeTest") {
    group = "verification"
    description = "Runs the opt-in OpenAI realtime transcription smoke test"
    useJUnitPlatform { includeTags("openai-smoke") }
    shouldRunAfter(tasks.test)
}
```

Run only when a consented short Korean PCM fixture and key are available:

```bash
rtk env OPENAI_API_KEY='<secret>' OPENAI_STT_SMOKE_PCM_PATH='/absolute/path/to/korean-pcm16-24k-mono.pcm' ./gradlew openAiSmokeTest
```

Expected: PASS with delta and completed received. Never print or commit the key/audio/transcript.

- [ ] **Step 6: Commit**

```bash
rtk git add build.gradle.kts src/test/resources/application-test.yml src/test/kotlin/com/heymoa/support/openai src/test/kotlin/com/heymoa/transcription
rtk git commit -m "test: cover OpenAI transcription boundaries"
```

---

### Task 11: Full Verification and Scope Audit

**Files:**
- Modify only when verification exposes a mismatch: files already named above
- Do not modify generated artifacts under `build/`

**Interfaces:**
- Produces: a formatting-clean, test-green implementation matching both OpenAPI and AsyncAPI contracts
- Consumes: all prior tasks

- [ ] **Step 1: Run focused high-risk tests**

```bash
rtk ./gradlew test \
  --tests 'com.heymoa.user.infra.persistence.UserDaoIT' \
  --tests 'com.heymoa.user.presentation.api.UserControllerE2eTest' \
  --tests 'com.heymoa.support.InitialSchemaIT' \
  --tests 'com.heymoa.transcription.application.StartTranscriptionSessionServiceIT' \
  --tests 'com.heymoa.transcription.application.PersistTranscriptSegmentHandlerIT' \
  --tests 'com.heymoa.transcription.application.TranscriptionStreamHandlerTest' \
  --tests 'com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionClientTest' \
  --tests 'com.heymoa.transcription.presentation.ws.TranscriptionWebSocketHandlerE2eTest'
```

Expected: PASS.

- [ ] **Step 2: Validate both API contracts**

```bash
rtk ./gradlew test openapi3
rtk npx --yes @asyncapi/cli validate asyncapi.yml
rtk rg -n -C 8 "CurrentUserResponse|image:" build/api-spec/openapi3.yml
rtk rg -n -C 6 "startTranscriptionSession|startedAtMs|endReason" build/api-spec/openapi3.yml
```

Expected: Gradle and AsyncAPI validation PASS; current-user `image` is required and nullable with URI example; generated REST POST has no body; timestamps are required; AsyncAPI examples match actual DTO output.

- [ ] **Step 3: Run formatting and the complete build**

```bash
rtk ./gradlew spotlessCheck build
```

Expected: BUILD SUCCESSFUL. If formatting fails, run `rtk ./gradlew spotlessApply`, inspect the diff, and rerun the same verification.

- [ ] **Step 4: Audit deleted abstractions, accidental provider scope, and secrets**

```bash
rtk rg -n "StreamingStt|AudioArchive|AudioFormat|FakeStreamingStt|FakeAudioArchive|segmentKey|STT_FAILURE|AUDIO_ARCHIVE_FAILURE" src
rtk rg -n "gpt-4o-transcribe|gpt-4o-mini-transcribe|whisper-1|stomp|sockjs|socket.io" build.gradle.kts src/main asyncapi.yml
rtk rg -n "Folder|folder|folders|folder_notes|idx_transcript_segments_session_sequence|idx_transcription_sessions_note_created" src/main src/test
rtk rg -n "idx_projects_workspace_created|idx_notes_project_created|idx_transcription_sessions_note_started|uk_transcription_sessions_note_open|uk_transcript_segments_session_sequence" src/main/resources/db/migration/V1__init.sql
rtk rg -n "OPENAI_API_KEY=|Bearer sk-|api-key: sk-" . --glob '!build/**' --glob '!.git/**'
rtk git diff --check
rtk git status --short
```

Expected: deleted abstraction, Folder/old-index, and secret searches have no hits; the V1 index search returns all five retained indexes; alternate models/protocols have no production implementation hit; no whitespace errors; only intentional source/document changes remain.

- [ ] **Step 5: Compare success criteria with runtime evidence**

Confirm each item has a passing test or validated document:

- raw binary PCM plus commit/stop and JSON server events
- partial not persisted, final persisted before send
- 15-second fallback commit and PCM-derived non-null timestamps
- out-of-order/duplicate/empty completion handling
- normal drain completion and abnormal interruption preserving finals
- cookie authentication, Origin restriction, access isolation, one socket per session
- `/v1/users/me` always includes nullable `image`, and generated OpenAPI marks it required plus nullable
- V1 has no Folder tables/code, uses deterministic project/session indexes, and has no duplicate segment index
- bodyless REST create, OpenAPI generation, AsyncAPI validation
- concrete OpenAI adapter without provider/archive interfaces or profile Fake
- metrics/logs without audio, transcript text, or secrets

- [ ] **Step 6: Commit verification-only adjustments when present**

```bash
rtk git status --short
rtk git add AGENTS.md asyncapi.yml build.gradle.kts src/main/resources/application.yml src/main/resources/db/migration/V1__init.sql src/test/resources/application-test.yml src/main/kotlin/com/heymoa/user src/test/kotlin/com/heymoa/user src/main/kotlin/com/heymoa/note src/main/kotlin/com/heymoa/transcription src/test/kotlin/com/heymoa/transcription src/test/kotlin/com/heymoa/support src/test/kotlin/com/heymoa/support/openai
rtk git commit -m "chore: verify OpenAI realtime transcription"
```

Skip the commit if verification changed no files. Do not stage `build/`.

## Official Protocol References

- [OpenAI Realtime transcription](https://developers.openai.com/api/docs/guides/realtime-transcription)
- [OpenAI Realtime WebSocket](https://developers.openai.com/api/docs/guides/realtime-websocket)
- [GPT-Realtime-Whisper](https://developers.openai.com/api/docs/models/gpt-realtime-whisper)
- [AsyncAPI 3.0 specification](https://www.asyncapi.com/docs/reference/specification/v3.0.0)
- [AsyncAPI validation guide](https://www.asyncapi.com/docs/guides/validate)
