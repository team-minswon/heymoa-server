# APP-67 회의 종료 + 분석 잡 생성 + AI 디스패치 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회의 종료 액션이 노트를 ENDED로 전이시키고 분석 잡을 생성해 heymoa-ai로 디스패치한다.

**Architecture:** 신규 `com.heymoa.analysis` 모듈(domain/application/infra/presentation). 회의 종료 = `Note.meetingStatus` 전이 + `AnalysisJob(PENDING)` 생성(한 트랜잭션) → 커밋 후 컨트롤러가 디스패치 핸들러 호출 → HTTP Interface로 heymoa-ai `POST /internal/v1/analyses` → 202 시 `RUNNING`. 실패 시 `PENDING` 유지(복구는 APP-73 워치독).

**Tech Stack:** Kotlin + Spring Boot 3.5.16, JPA(@Tsid), Flyway, HTTP Interface(`@PostExchange`) + `RestClient`, Kotest(도메인 단위) + JUnit/AssertJ(IT) + restdocs-api-spec(DocsTest), MockRestServiceServer(클라이언트 테스트 — WireMock 의존성 추가 없이 spring-test 내장 사용).

**설계 문서:** `docs/superpowers/specs/2026-07-21-app-67-meeting-end-analysis-design.md` (이 저장소)
**저장소:** `/Users/kms/Desktop/heymoa/heymoa-server`, 베이스 브랜치 `dev`, 작업 브랜치 `feature/app-67-meeting-end-analysis-dispatch`

## Global Constraints

- ID는 전부 13자 TSID 문자열 (`@Tsid`, `@Column(length = 13)`)
- 예외는 `BaseException` 상속 + `GlobalExceptionHandler`의 when 절 + `AppErrorType` 매핑
- 도메인 단위 테스트는 Kotest `DescribeSpec`, IT는 `AbstractIntegrationTest` 상속 + 생성자 주입, DocsTest는 `@WebMvcTest` + `AbstractDocsTest`
- 커밋 메시지는 기존 컨벤션(`feat:`, `test:` 등 conventional commits) 사용
- 계약 준수: `docs/contracts/heymoa-ai.openapi.yml`의 `CreateAnalysisRequest` — `analysisId`, `noteId`, `callbackUrl`, `segments[{text, startMs, endMs}]` (`language`/`participants`는 생략)
- 검증 명령: `./gradlew test --tests "<클래스>"`, 마지막에 `./gradlew build openapi3`

---

### Task 1: 브랜치 + V3 마이그레이션 + Note.meetingStatus

**Files:**
- Create: `src/main/resources/db/migration/V3__meeting_end_analysis_jobs.sql`
- Modify: `src/main/kotlin/com/heymoa/note/domain/Note.kt`
- Create: `src/main/kotlin/com/heymoa/note/domain/MeetingStatus.kt`
- Test: `src/test/kotlin/com/heymoa/note/domain/NoteTest.kt` (추가)

**Interfaces:**
- Produces: `MeetingStatus { IN_PROGRESS, ENDED }`, `Note.meetingStatus: MeetingStatus`, `Note.endMeeting()`

- [ ] **Step 1: 브랜치 생성**

```bash
cd /Users/kms/Desktop/heymoa/heymoa-server
git checkout dev && git pull && git checkout -b feature/app-67-meeting-end-analysis-dispatch
```

- [ ] **Step 2: 실패하는 도메인 테스트 추가**

`NoteTest.kt`의 `DescribeSpec({ ... })` 블록 마지막에 추가:

```kotlin
describe("회의를 종료하면") {
    it("IN_PROGRESS에서 ENDED로 전이한다") {
        val note = Note.create("0HZX2K7M9Q4AB", "회의")

        note.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
        note.endMeeting()
        note.meetingStatus shouldBe MeetingStatus.ENDED
    }

    it("이미 종료된 회의는 다시 종료할 수 없다") {
        val note = Note.create("0HZX2K7M9Q4AB", "회의")
        note.endMeeting()

        shouldThrow<IllegalArgumentException> { note.endMeeting() }
    }
})
```

- [ ] **Step 3: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.note.domain.NoteTest"`
Expected: FAIL — `meetingStatus`/`endMeeting` unresolved (컴파일 에러)

- [ ] **Step 4: 구현**

`MeetingStatus.kt`:

```kotlin
package com.heymoa.note.domain

enum class MeetingStatus {
    IN_PROGRESS,
    ENDED,
}
```

`Note.kt` — `title` 프로퍼티 아래에 추가 (import `jakarta.persistence.EnumType`, `jakarta.persistence.Enumerated`):

```kotlin
@Enumerated(EnumType.STRING)
@Column(length = 20, nullable = false)
var meetingStatus: MeetingStatus = MeetingStatus.IN_PROGRESS
    protected set

fun endMeeting() {
    require(meetingStatus == MeetingStatus.IN_PROGRESS) { "이미 종료된 회의입니다." }
    meetingStatus = MeetingStatus.ENDED
}
```

`V3__meeting_end_analysis_jobs.sql`:

```sql
ALTER TABLE notes
  ADD COLUMN meeting_status VARCHAR(20) NOT NULL DEFAULT 'IN_PROGRESS';

CREATE TABLE analysis_jobs
(
  id         VARCHAR(13)                 NOT NULL,
  note_id    VARCHAR(13)                 NOT NULL,
  status     VARCHAR(20)                 NOT NULL,
  created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_analysis_jobs PRIMARY KEY (id),
  CONSTRAINT fk_analysis_jobs_note FOREIGN KEY (note_id) REFERENCES notes (id)
);

CREATE INDEX idx_analysis_jobs_note_id ON analysis_jobs (note_id);
```

- [ ] **Step 5: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.note.domain.NoteTest"`
Expected: PASS

- [ ] **Step 6: 커밋**

```bash
git add src/main/resources/db/migration/V3__meeting_end_analysis_jobs.sql src/main/kotlin/com/heymoa/note/domain/ src/test/kotlin/com/heymoa/note/domain/NoteTest.kt
git commit -m "feat: Note 회의 상태(meetingStatus)와 V3 마이그레이션 추가"
```

---

### Task 2: AnalysisJob 도메인 + 리포지토리

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/domain/AnalysisJob.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/domain/AnalysisJobStatus.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/AnalysisJobRepository.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobRepositoryImpl.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/domain/AnalysisJobTest.kt`

**Interfaces:**
- Produces: `AnalysisJob.create(noteId): AnalysisJob`, `AnalysisJob.markRunning()`, `AnalysisJobStatus { PENDING, RUNNING, SUCCEEDED, FAILED }`, `AnalysisJobRepository { save, findById, existsActiveByNoteId }`

- [ ] **Step 1: 실패하는 테스트**

`AnalysisJobTest.kt`:

```kotlin
package com.heymoa.analysis.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AnalysisJobTest :
    DescribeSpec({
        describe("AnalysisJob을 생성하면") {
            it("PENDING 상태로 시작한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.noteId shouldBe "0HZX2K7M9Q4AB"
                job.status shouldBe AnalysisJobStatus.PENDING
            }

            it("열세 자리가 아닌 노트 ID를 거부한다") {
                shouldThrow<IllegalArgumentException> { AnalysisJob.create("short") }
            }
        }

        describe("markRunning을 호출하면") {
            it("PENDING에서 RUNNING으로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markRunning()

                job.status shouldBe AnalysisJobStatus.RUNNING
            }

            it("PENDING이 아니면 거부한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markRunning()

                shouldThrow<IllegalArgumentException> { job.markRunning() }
            }
        }
    })
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.domain.AnalysisJobTest"`
Expected: FAIL (컴파일 에러)

- [ ] **Step 3: 구현**

`AnalysisJobStatus.kt`:

```kotlin
package com.heymoa.analysis.domain

enum class AnalysisJobStatus {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
}
```

`AnalysisJob.kt`:

```kotlin
package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "analysis_jobs")
class AnalysisJob private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var status: AnalysisJobStatus = AnalysisJobStatus.PENDING
        protected set

    init {
        require(noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
    }

    fun markRunning() {
        require(status == AnalysisJobStatus.PENDING) { "PENDING 잡만 RUNNING으로 전이할 수 있습니다." }
        status = AnalysisJobStatus.RUNNING
    }

    companion object {
        fun create(noteId: String): AnalysisJob = AnalysisJob(noteId)
    }
}
```

`AnalysisJobRepository.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob

interface AnalysisJobRepository {
    fun save(job: AnalysisJob): AnalysisJob

    fun findById(id: String): AnalysisJob?

    fun existsActiveByNoteId(noteId: String): Boolean
}
```

`AnalysisJobJpaRepository.kt`:

```kotlin
package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import org.springframework.data.jpa.repository.JpaRepository

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, String> {
    fun existsByNoteIdAndStatusIn(noteId: String, statuses: Collection<AnalysisJobStatus>): Boolean
}
```

`AnalysisJobRepositoryImpl.kt`:

```kotlin
package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class AnalysisJobRepositoryImpl(private val jpaRepository: AnalysisJobJpaRepository) : AnalysisJobRepository {
    override fun save(job: AnalysisJob): AnalysisJob = jpaRepository.save(job)

    override fun findById(id: String): AnalysisJob? = jpaRepository.findByIdOrNull(id)

    override fun existsActiveByNoteId(noteId: String): Boolean = jpaRepository.existsByNoteIdAndStatusIn(
        noteId,
        listOf(AnalysisJobStatus.PENDING, AnalysisJobStatus.RUNNING),
    )
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.domain.AnalysisJobTest"`
Expected: PASS

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis src/test/kotlin/com/heymoa/analysis
git commit -m "feat: AnalysisJob 도메인과 리포지토리 추가"
```

---

### Task 3: AI 클라이언트 (HTTP Interface + RestClient)

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApi.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApiConfig.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/infra/ai/AnalysisProperties.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/infra/ai/dto/CreateAnalysisApiRequest.kt`
- Modify: `src/main/resources/application.yml` (`transcription:` 블록 위나 아래 최상위에 `analysis:` 추가)
- Test: `src/test/kotlin/com/heymoa/analysis/infra/ai/HeymoaAiApiTest.kt`

**Interfaces:**
- Produces: `HeymoaAiApi.createAnalysis(request: CreateAnalysisApiRequest): AnalysisAcceptedApiResponse`, `CreateAnalysisApiRequest(analysisId, noteId, callbackUrl, segments: List<SegmentPayload>)`, `SegmentPayload(text, startMs, endMs)`, `AnalysisProperties(ai: AiProperties(baseUrl: URI, callbackBaseUrl: URI))`
- 주의: 타임아웃은 Boot 내장 `spring.http.client.*`로 설정 — 커스텀 requestFactory를 만들지 않는다 (MockRestServiceServer 바인딩 유지 목적)

- [ ] **Step 1: 실패하는 테스트**

`HeymoaAiApiTest.kt`:

```kotlin
package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.http.HttpMethod
import org.springframework.web.client.RestClient
import java.net.URI

class HeymoaAiApiTest {
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val properties = AnalysisProperties(
        AnalysisProperties.AiProperties(
            baseUrl = URI("http://ai.test"),
            callbackBaseUrl = URI("http://server.test"),
        ),
    )
    private val api = HeymoaAiApiConfig().heymoaAiApi(builder, properties)

    @Test
    fun `계약 필드로 분석 생성을 호출하고 202 응답을 파싱한다`() {
        server.expect(requestTo("http://ai.test/internal/v1/analyses"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.analysisId").value("0K9GVJT2C4Q1Z"))
            .andExpect(jsonPath("$.noteId").value("0HZX2K7M9Q4AB"))
            .andExpect(jsonPath("$.callbackUrl").value("http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z"))
            .andExpect(jsonPath("$.segments[0].text").value("안건 공유"))
            .andExpect(jsonPath("$.segments[0].startMs").value(0))
            .andExpect(jsonPath("$.segments[0].endMs").value(1200))
            .andRespond(
                withStatus(HttpStatus.ACCEPTED)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""{"analysisId":"0K9GVJT2C4Q1Z","status":"ACCEPTED"}"""),
            )

        val response = api.createAnalysis(
            CreateAnalysisApiRequest(
                analysisId = "0K9GVJT2C4Q1Z",
                noteId = "0HZX2K7M9Q4AB",
                callbackUrl = "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z",
                segments = listOf(SegmentPayload(text = "안건 공유", startMs = 0, endMs = 1200)),
            ),
        )

        assertThat(response.analysisId).isEqualTo("0K9GVJT2C4Q1Z")
        server.verify()
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.infra.ai.HeymoaAiApiTest"`
Expected: FAIL (컴파일 에러)

- [ ] **Step 3: 구현**

`AnalysisProperties.kt`:

```kotlin
package com.heymoa.analysis.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
) {
    data class AiProperties(
        val baseUrl: URI,
        val callbackBaseUrl: URI,
    )
}
```

`dto/CreateAnalysisApiRequest.kt`:

```kotlin
package com.heymoa.analysis.infra.ai.dto

data class CreateAnalysisApiRequest(
    val analysisId: String,
    val noteId: String,
    val callbackUrl: String,
    val segments: List<SegmentPayload>,
)

data class SegmentPayload(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class AnalysisAcceptedApiResponse(
    val analysisId: String,
    val status: String,
)
```

`HeymoaAiApi.kt`:

```kotlin
package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.infra.ai.dto.AnalysisAcceptedApiResponse
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.service.annotation.PostExchange

interface HeymoaAiApi {
    @PostExchange("/internal/v1/analyses")
    fun createAnalysis(@RequestBody request: CreateAnalysisApiRequest): AnalysisAcceptedApiResponse
}
```

`HeymoaAiApiConfig.kt`:

```kotlin
package com.heymoa.analysis.infra.ai

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import org.springframework.web.client.support.RestClientAdapter
import org.springframework.web.service.invoker.HttpServiceProxyFactory

@Configuration
class HeymoaAiApiConfig {
    @Bean
    fun heymoaAiApi(builder: RestClient.Builder, properties: AnalysisProperties): HeymoaAiApi {
        val restClient = builder.baseUrl(properties.ai.baseUrl.toString()).build()
        return HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
            .build()
            .createClient(HeymoaAiApi::class.java)
    }
}
```

`application.yml` — 최상위에 추가 (`transcription:` 블록과 같은 들여쓰기 레벨), `spring:` 블록에는 `http.client` 타임아웃 추가:

```yaml
analysis:
  ai:
    base-url: http://localhost:8000
    callback-base-url: http://localhost:8080
```

`spring:` 블록 하위 (기존 키 유지, `http:` 키가 없다면 추가):

```yaml
  http:
    client:
      connect-timeout: 3s
      read-timeout: 10s
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.infra.ai.HeymoaAiApiTest"`
Expected: PASS

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/infra/ai src/test/kotlin/com/heymoa/analysis/infra src/main/resources/application.yml
git commit -m "feat: heymoa-ai HTTP Interface 클라이언트 추가"
```

---

### Task 4: 회의 종료 서비스 + 예외 매핑

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/application/EndMeetingService.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/dto/AnalysisJobResult.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/exception/MeetingAlreadyEndedException.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/exception/MeetingNotEndedException.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/exception/AnalysisInProgressException.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSessionEndReason.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/application/EndMeetingServiceIT.kt`

**Interfaces:**
- Consumes: Task 1 `Note.endMeeting()`/`meetingStatus`, Task 2 `AnalysisJobRepository`, 기존 `NoteAccessHandler.requireNoteMemberForUpdate`, `TranscriptionSessionRepository.findOpenByNoteId`, `ActiveTranscriptionSessionException`
- Produces: `EndMeetingService.invoke(userId: String, noteId: String): AnalysisJobResult`, `AnalysisJobResult(analysisId, noteId, status)`, `TranscriptionSessionEndReason.MEETING_ENDED`

- [ ] **Step 1: 실패하는 IT**

`EndMeetingServiceIT.kt` (fixture 헬퍼는 `StartTranscriptionSessionServiceIT`와 동일 패턴):

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.util.UUID

class EndMeetingServiceIT(
    private val service: EndMeetingService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `회의를 종료하면 노트가 ENDED가 되고 PENDING 잡이 생성된다`() {
        val fixture = saveFixture()

        val result = service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(result.noteId).isEqualTo(fixture.note.id)
        assertThat(result.status).isEqualTo(AnalysisJobStatus.PENDING)
        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val job = analysisJobJpaRepository.findById(result.analysisId).orElseThrow()
        assertThat(job.status).isEqualTo(AnalysisJobStatus.PENDING)
    }

    @Test
    fun `이미 종료된 회의는 거부한다`() {
        val fixture = saveFixture()
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `ACTIVE 전사 세션이 있으면 거부한다`() {
        val fixture = saveFixture()
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            clock.instant().plusSeconds(60),
        )
        session.activate(clock.instant())
        sessionJpaRepository.saveAndFlush(session)

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    @Test
    fun `READY 전사 세션은 중단하고 종료를 진행한다`() {
        val fixture = saveFixture()
        val ready = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), clock.instant().plusSeconds(60)),
        )

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        val interrupted = sessionJpaRepository.findById(requireNotNull(ready.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
    }

    private data class Fixture(val user: User, val note: Note)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return Fixture(user, note)
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.EndMeetingServiceIT"`
Expected: FAIL (컴파일 에러)

- [ ] **Step 3: 구현**

`TranscriptionSessionEndReason.kt` — 기존 enum에 값 추가:

```kotlin
MEETING_ENDED,
```

예외 3종 (각 파일, `NoteNotFoundException`과 동일 형태):

```kotlin
package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class MeetingAlreadyEndedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
```

```kotlin
class MeetingNotEndedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
```

```kotlin
class AnalysisInProgressException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
```

`AppErrorType.kt` — enum에 추가 (`// note` 섹션 뒤에 `// analysis` 섹션):

```kotlin
// analysis
MEETING_ALREADY_ENDED(HttpStatus.CONFLICT, "이미 종료된 회의입니다."),
MEETING_NOT_ENDED(HttpStatus.CONFLICT, "회의가 아직 종료되지 않았습니다."),
ANALYSIS_IN_PROGRESS(HttpStatus.CONFLICT, "이미 진행 중인 분석이 있습니다."),
```

`GlobalExceptionHandler.kt` — when 절에 추가 (import 포함):

```kotlin
is MeetingAlreadyEndedException -> AppErrorType.MEETING_ALREADY_ENDED
is MeetingNotEndedException -> AppErrorType.MEETING_NOT_ENDED
is AnalysisInProgressException -> AppErrorType.ANALYSIS_IN_PROGRESS
```

`dto/AnalysisJobResult.kt`:

```kotlin
package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisJobResult(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
) {
    companion object {
        fun from(job: AnalysisJob): AnalysisJobResult = AnalysisJobResult(
            analysisId = requireNotNull(job.id) { "저장된 분석 잡 ID가 없습니다." },
            noteId = job.noteId,
            status = job.status,
        )
    }
}
```

`EndMeetingService.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class EndMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val analysisJobRepository: AnalysisJobRepository,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): AnalysisJobResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw MeetingAlreadyEndedException()
        }
        transcriptionSessionRepository.findOpenByNoteId(noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.ACTIVE) {
                throw ActiveTranscriptionSessionException()
            }
            open.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, clock.instant())
        }
        note.endMeeting()
        val job = analysisJobRepository.save(AnalysisJob.create(noteId))
        return AnalysisJobResult.from(job)
    }
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.EndMeetingServiceIT"`
Expected: PASS (4 tests)

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis src/main/kotlin/com/heymoa/common src/main/kotlin/com/heymoa/transcription/domain/TranscriptionSessionEndReason.kt src/test/kotlin/com/heymoa/analysis
git commit -m "feat: 회의 종료 서비스와 분석 잡 생성 추가"
```

---

### Task 5: 재분석 서비스

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/application/RequestAnalysisService.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/application/RequestAnalysisServiceIT.kt`

**Interfaces:**
- Consumes: Task 4의 예외·`AnalysisJobResult`, Task 2의 `AnalysisJobRepository.existsActiveByNoteId`
- Produces: `RequestAnalysisService.invoke(userId: String, noteId: String): AnalysisJobResult`

- [ ] **Step 1: 실패하는 IT**

`RequestAnalysisServiceIT.kt` (fixture 헬퍼는 Task 4의 `saveFixture()`와 동일 — 그대로 복사):

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class RequestAnalysisServiceIT(
    private val service: RequestAnalysisService,
    private val endMeetingService: EndMeetingService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `종료된 회의에서 진행 중 잡이 없으면 새 잡을 생성한다`() {
        val fixture = saveFixture()
        val first = endMeetingService(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))
        // FAILED 전이는 APP-72에서 추가되므로, 여기서는 잡을 삭제해 '진행 중 잡 없음' 상태를 만든다
        analysisJobJpaRepository.deleteById(first.analysisId)

        val result = service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(result.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(result.analysisId).isNotEqualTo(first.analysisId)
    }

    @Test
    fun `회의가 종료되지 않았으면 거부한다`() {
        val fixture = saveFixture()

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotEndedException::class.java)
    }

    @Test
    fun `진행 중인 잡이 있으면 거부한다`() {
        val fixture = saveFixture()
        endMeetingService(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(AnalysisInProgressException::class.java)
    }

    private data class Fixture(val user: User, val note: Note)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return Fixture(user, note)
    }
}
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.RequestAnalysisServiceIT"`
Expected: FAIL (컴파일 에러)

- [ ] **Step 3: 구현**

`RequestAnalysisService.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class RequestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobRepository: AnalysisJobRepository,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): AnalysisJobResult {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (note.meetingStatus != MeetingStatus.ENDED) {
            throw MeetingNotEndedException()
        }
        if (analysisJobRepository.existsActiveByNoteId(noteId)) {
            throw AnalysisInProgressException()
        }
        val job = analysisJobRepository.save(AnalysisJob.create(noteId))
        return AnalysisJobResult.from(job)
    }
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.RequestAnalysisServiceIT"`
Expected: PASS (3 tests)

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/application/RequestAnalysisService.kt src/test/kotlin/com/heymoa/analysis/application/RequestAnalysisServiceIT.kt
git commit -m "feat: 재분석 요청 서비스 추가"
```

---

### Task 6: 디스패치 핸들러 (202 → RUNNING, 실패 → PENDING 유지)

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/application/AnalysisDispatchHandler.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/AnalysisJobStatusHandler.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/application/AnalysisDispatchHandlerTest.kt`

**Interfaces:**
- Consumes: Task 3 `HeymoaAiApi`/`AnalysisProperties`/DTO, Task 4 `AnalysisJobResult`, 기존 `TranscriptQueryDao.findAllByNoteId(noteId): List<TranscriptSegmentProjection>` (`startedAtMs`/`endedAtMs` 필드)
- Produces: `AnalysisDispatchHandler.dispatch(job: AnalysisJobResult)`, `AnalysisJobStatusHandler.markRunning(analysisId: String)`

- [ ] **Step 1: 실패하는 단위 테스트**

`AnalysisDispatchHandlerTest.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.analysis.infra.ai.dto.AnalysisAcceptedApiResponse
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.web.client.RestClientException
import java.net.URI

class AnalysisDispatchHandlerTest :
    DescribeSpec({
        val api = mockk<HeymoaAiApi>()
        val transcriptQueryDao = mockk<TranscriptQueryDao>()
        val statusHandler = mockk<AnalysisJobStatusHandler>()
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://ai.test"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        val handler = AnalysisDispatchHandler(api, transcriptQueryDao, statusHandler, properties)
        val job = AnalysisJobResult("0K9GVJT2C4Q1Z", "0HZX2K7M9Q4AB", AnalysisJobStatus.PENDING)
        val segments = listOf(
            TranscriptSegmentProjection("0SEG000000001", "0SES000000001", 1, "안건 공유", 0, 1200),
        )

        describe("디스패치가 202를 받으면") {
            it("계약 payload를 보내고 잡을 RUNNING으로 전이한다") {
                val captured = slot<CreateAnalysisApiRequest>()
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(capture(captured)) } returns
                    AnalysisAcceptedApiResponse("0K9GVJT2C4Q1Z", "ACCEPTED")
                every { statusHandler.markRunning("0K9GVJT2C4Q1Z") } just Runs

                handler.dispatch(job)

                captured.captured.analysisId shouldBe "0K9GVJT2C4Q1Z"
                captured.captured.noteId shouldBe "0HZX2K7M9Q4AB"
                captured.captured.callbackUrl shouldBe
                    "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z"
                captured.captured.segments.single().startMs shouldBe 0L
                captured.captured.segments.single().endMs shouldBe 1200L
                verify(exactly = 1) { statusHandler.markRunning("0K9GVJT2C4Q1Z") }
            }
        }

        describe("디스패치가 실패하면") {
            it("예외를 삼키고 상태를 바꾸지 않는다") {
                every { transcriptQueryDao.findAllByNoteId("0HZX2K7M9Q4AB") } returns segments
                every { api.createAnalysis(any()) } throws RestClientException("connection refused")

                handler.dispatch(job)

                verify(exactly = 0) { statusHandler.markRunning(any()) }
            }
        }
    })
```

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.AnalysisDispatchHandlerTest"`
Expected: FAIL (컴파일 에러)

- [ ] **Step 3: 구현**

`AnalysisJobStatusHandler.kt`:

```kotlin
package com.heymoa.analysis.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class AnalysisJobStatusHandler(
    private val analysisJobRepository: AnalysisJobRepository,
) {
    @Transactional
    fun markRunning(analysisId: String) {
        analysisJobRepository.findById(analysisId)?.markRunning()
    }
}
```

`AnalysisDispatchHandler.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.analysis.infra.ai.HeymoaAiApi
import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import com.heymoa.transcription.application.TranscriptQueryDao
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class AnalysisDispatchHandler(
    private val api: HeymoaAiApi,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val statusHandler: AnalysisJobStatusHandler,
    private val properties: AnalysisProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun dispatch(job: AnalysisJobResult) {
        val request = CreateAnalysisApiRequest(
            analysisId = job.analysisId,
            noteId = job.noteId,
            callbackUrl = "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/analyses/${job.analysisId}",
            segments = transcriptQueryDao.findAllByNoteId(job.noteId).map {
                SegmentPayload(text = it.text, startMs = it.startedAtMs, endMs = it.endedAtMs)
            },
        )
        runCatching { api.createAnalysis(request) }
            .onSuccess { statusHandler.markRunning(job.analysisId) }
            .onFailure { e ->
                log.warn(
                    "분석 디스패치 실패, PENDING 유지 (워치독 재시도 대상): analysisId={}, noteId={}",
                    job.analysisId,
                    job.noteId,
                    e,
                )
            }
    }
}
```

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.AnalysisDispatchHandlerTest"`
Expected: PASS (2 tests)

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/application src/test/kotlin/com/heymoa/analysis/application/AnalysisDispatchHandlerTest.kt
git commit -m "feat: 분석 잡 AI 디스패치 핸들러 추가"
```

---

### Task 7: AnalysisController + DocsTest

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/presentation/api/AnalysisController.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisResponse.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisControllerDocsTest.kt`

**Interfaces:**
- Consumes: Task 4/5 서비스, Task 6 `AnalysisDispatchHandler.dispatch`
- Produces: `POST /v1/notes/{noteId}/meeting-end`, `POST /v1/notes/{noteId}/analyses` — 둘 다 `202 Accepted` + `AppResponse<AnalysisResponse>`

- [ ] **Step 1: 컨트롤러 + DTO 구현** (DocsTest가 컨트롤러 없이는 컴파일 불가하므로 구현 먼저)

`dto/AnalysisResponse.kt`:

```kotlin
package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisResponse(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
) {
    companion object {
        fun from(result: AnalysisJobResult): AnalysisResponse = AnalysisResponse(
            analysisId = result.analysisId,
            noteId = result.noteId,
            status = result.status,
        )
    }
}
```

`AnalysisController.kt`:

```kotlin
package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AnalysisDispatchHandler
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.RequestAnalysisService
import com.heymoa.analysis.presentation.api.dto.AnalysisResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisController(
    private val endMeetingService: EndMeetingService,
    private val requestAnalysisService: RequestAnalysisService,
    private val analysisDispatchHandler: AnalysisDispatchHandler,
) {
    @PostMapping("/v1/notes/{noteId}/meeting-end")
    fun endMeeting(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<AnalysisResponse>> {
        val result = endMeetingService(principal.userId, noteId)
        analysisDispatchHandler.dispatch(result)
        return ResponseEntity.accepted().body(AppResponse.success(AnalysisResponse.from(result)))
    }

    @PostMapping("/v1/notes/{noteId}/analyses")
    fun requestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<AnalysisResponse>> {
        val result = requestAnalysisService(principal.userId, noteId)
        analysisDispatchHandler.dispatch(result)
        return ResponseEntity.accepted().body(AppResponse.success(AnalysisResponse.from(result)))
    }
}
```

- [ ] **Step 2: DocsTest 작성** — 헬퍼 시그니처·에러 문서화 형식은 `NoteControllerDocsTest.kt`를 열어 그대로 따른다 (특히 `resourceDetails`, `AppResponseDocumentation.successResponseFields`, 에러 케이스 문서화 방식). 최소 케이스:

```kotlin
package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.analysis.application.AnalysisDispatchHandler
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.RequestAnalysisService
import com.heymoa.analysis.application.dto.AnalysisJobResult
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(AnalysisController::class)
class AnalysisControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var endMeetingService: EndMeetingService

    @MockkBean
    private lateinit var requestAnalysisService: RequestAnalysisService

    @MockkBean
    private lateinit var analysisDispatchHandler: AnalysisDispatchHandler

    private val result = AnalysisJobResult("0K9GVJT2C4Q1Z", DocsFixtures.NOTE_ID, AnalysisJobStatus.PENDING)

    @Test
    @WithMockMember
    fun `회의를 종료하고 분석을 시작한다`() {
        every { endMeetingService(any(), DocsFixtures.NOTE_ID) } returns result
        every { analysisDispatchHandler.dispatch(result) } just Runs

        mockMvc.perform(post("/v1/notes/{noteId}/meeting-end", DocsFixtures.NOTE_ID))
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.analysisId").value("0K9GVJT2C4Q1Z"))
            .andDo(
                document(
                    identifier = "endMeeting_Success",
                    // resourceDetails는 NoteControllerDocsTest의 noteResource 패턴을 따라
                    // 태그 "Analysis", 요약 "회의 종료", responseSchema "AnalysisResponse"로 작성
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 ID", DocsFixtures.NOTE_ID)),
                        responseFields(
                            AppResponseDocumentation.successResponseFields(
                                tsidField("data.analysisId", "분석 잡 ID", "0K9GVJT2C4Q1Z"),
                                tsidField("data.noteId", "노트 ID", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.status").description("분석 잡 상태").docsField(
                                    type = JsonFieldType.STRING,
                                    example = "PENDING",
                                ),
                            ),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `이미 종료된 회의는 409를 반환한다`() {
        every { endMeetingService(any(), DocsFixtures.NOTE_ID) } throws MeetingAlreadyEndedException()

        mockMvc.perform(post("/v1/notes/{noteId}/meeting-end", DocsFixtures.NOTE_ID))
            .andExpect(status().isConflict)
            .andDo(
                document(
                    identifier = "endMeeting_MeetingAlreadyEndedException",
                    snippets = arrayOf(
                        responseFields(AppResponseDocumentation.errorResponseFields()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `재분석을 요청한다`() {
        every { requestAnalysisService(any(), DocsFixtures.NOTE_ID) } returns result
        every { analysisDispatchHandler.dispatch(result) } just Runs

        mockMvc.perform(post("/v1/notes/{noteId}/analyses", DocsFixtures.NOTE_ID))
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.analysisId").value("0K9GVJT2C4Q1Z"))
            .andDo(
                document(
                    identifier = "requestAnalysis_Success",
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 ID", DocsFixtures.NOTE_ID)),
                        responseFields(
                            AppResponseDocumentation.successResponseFields(
                                tsidField("data.analysisId", "분석 잡 ID", "0K9GVJT2C4Q1Z"),
                                tsidField("data.noteId", "노트 ID", DocsFixtures.NOTE_ID),
                                fieldWithPath("data.status").description("분석 잡 상태").docsField(
                                    type = JsonFieldType.STRING,
                                    example = "PENDING",
                                ),
                            ),
                        ),
                    ),
                ),
            )
    }
}
```

주의: `resourceDetails`/에러 문서화의 정확한 형식(Schema, `AppResponseDocumentation` 사용법, 401/404 케이스 추가 여부)은 반드시 `NoteControllerDocsTest.kt`의 실제 코드에 맞춘다. 기존 DocsTest가 에러 케이스마다 문서화한다면 `endMeeting_Unauthorized`, `requestAnalysis_MeetingNotEndedException`, `requestAnalysis_AnalysisInProgressException`도 같은 형식으로 추가.

- [ ] **Step 3: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.presentation.api.AnalysisControllerDocsTest"`
Expected: PASS

- [ ] **Step 4: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/presentation src/test/kotlin/com/heymoa/analysis/presentation
git commit -m "feat: 회의 종료·재분석 API 추가"
```

---

### Task 8: ENDED 노트 전사 차단 + meetingStatus 노출

**Files:**
- Modify: `src/main/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionService.kt`
- Modify: `src/main/kotlin/com/heymoa/note/application/dto/NoteResult.kt`, `NoteProjection.kt` (`@QueryProjection` 생성자에 필드 추가)
- Modify: `src/main/kotlin/com/heymoa/note/infra/persistence/NoteQueryDaoImpl.kt` (projection에 `note.meetingStatus` 추가)
- Modify: `src/main/kotlin/com/heymoa/note/presentation/api/dto/NoteResponse.kt`
- Modify: `src/test/kotlin/com/heymoa/note/presentation/api/NoteControllerDocsTest.kt` (응답 필드에 meetingStatus 추가)
- Test: `src/test/kotlin/com/heymoa/transcription/application/StartTranscriptionSessionServiceIT.kt` (케이스 추가)

**Interfaces:**
- Consumes: Task 1 `MeetingStatus`, Task 4 `MeetingAlreadyEndedException`
- Produces: `NoteResponse.meetingStatus: MeetingStatus` (public API 응답 필드)

- [ ] **Step 1: 실패하는 IT 케이스 추가**

`StartTranscriptionSessionServiceIT.kt`에 추가:

```kotlin
@Test
fun `종료된 회의의 노트에는 세션 생성을 거부한다`() {
    val fixture = saveFixture()
    fixture.note.endMeeting()
    noteJpaRepository.saveAndFlush(fixture.note)

    assertThatThrownBy { service(command(fixture)) }
        .isInstanceOf(MeetingAlreadyEndedException::class.java)
}
```

(import: `com.heymoa.analysis.application.exception.MeetingAlreadyEndedException`)

- [ ] **Step 2: 실패 확인**

Run: `./gradlew test --tests "com.heymoa.transcription.application.StartTranscriptionSessionServiceIT"`
Expected: 새 케이스 FAIL (예외 미발생)

- [ ] **Step 3: 구현**

`StartTranscriptionSessionService.kt` — `requireNoteMemberForUpdate` 호출을 반환값 받도록 바꾸고 검사 추가:

```kotlin
val note = noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
if (note.meetingStatus == MeetingStatus.ENDED) {
    throw MeetingAlreadyEndedException()
}
```

`NoteResult.kt` / `NoteProjection.kt` / `NoteResponse.kt` — 세 DTO 모두에 `val meetingStatus: MeetingStatus` 필드 추가, `from(...)` 매핑에 `note.meetingStatus`/`projection.meetingStatus` 반영. `NoteQueryDaoImpl.kt`의 `QNoteProjection(...)` 인자에 `note.meetingStatus` 추가 (KSP가 Q클래스 재생성).

`NoteControllerDocsTest.kt` — NoteResponse를 문서화하는 responseFields에 필드 추가 (기존 필드 나열부에 삽입):

```kotlin
fieldWithPath("data.meetingStatus").description("회의 상태").docsField(
    type = JsonFieldType.STRING,
    example = "IN_PROGRESS",
),
```

(정확한 삽입 위치는 기존 `noteResponseFields()` 류 헬퍼 내부 — 테스트 여러 개가 공유하면 한 곳만 수정하면 된다. `data.noteId` 문서화 필드 옆.)

- [ ] **Step 4: 통과 확인**

Run: `./gradlew test --tests "com.heymoa.transcription.application.StartTranscriptionSessionServiceIT" --tests "com.heymoa.note.presentation.api.NoteControllerDocsTest"`
Expected: PASS. NoteResult/NoteProjection 사용처 컴파일 에러가 나면 해당 매핑에 `meetingStatus` 전달 추가.

- [ ] **Step 5: 커밋**

```bash
git add src/main/kotlin/com/heymoa/transcription src/main/kotlin/com/heymoa/note src/test/kotlin
git commit -m "feat: 종료된 회의 전사 차단과 노트 응답 meetingStatus 노출"
```

---

### Task 9: 전체 빌드 + openapi3 산출 + 계약 미러 갱신

**Files:**
- Modify (docs repo): `/Users/kms/Desktop/heymoa/docs/contracts/heymoa-server.openapi.yml`

- [ ] **Step 1: 전체 빌드 + 스펙 산출**

```bash
cd /Users/kms/Desktop/heymoa/heymoa-server && ./gradlew build openapi3
```

Expected: BUILD SUCCESSFUL. `build/api-spec/openapi3.yml`에 `endMeeting`, `requestAnalysis` operation 존재:

```bash
grep -n "endMeeting\|requestAnalysis\|meetingStatus" build/api-spec/openapi3.yml | head
```

- [ ] **Step 2: docs repo 미러 갱신** (기존 파일의 2줄 생성물 헤더 유지)

```bash
head -3 /Users/kms/Desktop/heymoa/docs/contracts/heymoa-server.openapi.yml   # 헤더 확인
# 헤더(생성물 미러 주석) 이후 내용을 build/api-spec/openapi3.yml로 교체
```

- [ ] **Step 3: 커밋 + 푸시**

```bash
cd /Users/kms/Desktop/heymoa/heymoa-server
git push -u origin feature/app-67-meeting-end-analysis-dispatch
cd /Users/kms/Desktop/heymoa/docs
git add contracts/heymoa-server.openapi.yml
git commit -m "docs: heymoa-server 계약 미러 갱신 (회의 종료·재분석 API)"
git push
```

---

## 알려진 갭 (의도된 범위 제외)

- 디스패치 실패로 `PENDING`에 머문 잡은 APP-73(워치독) 전까지 자동 복구되지 않고, 재분석도 `ANALYSIS_IN_PROGRESS`로 막힌다 — APP-73이 해소
- `SUCCEEDED`/`FAILED` 전이와 callback endpoint는 APP-72
- 분석 요청 payload의 `language`/`participants`는 서버에 저장 데이터가 없어 생략 (계약상 optional)
