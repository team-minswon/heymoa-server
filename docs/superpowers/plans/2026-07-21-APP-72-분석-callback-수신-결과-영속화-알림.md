# APP-72 분석 callback 수신 + 결과 영속화 + 폴링 알림 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** heymoa-ai가 보낸 분석 결과 callback을 받아 `analysis_jobs`에 markdown으로 저장하고 잡을 SUCCEEDED/FAILED로 전이시키며, 프론트가 폴링할 최신 분석 조회 endpoint를 제공한다.

**Architecture:** APP-67(회의 종료 → 잡 생성 → AI 디스패치)의 반대 방향 완결편. AI callback을 `/internal/v1/callbacks/...`(permitAll)로 수신 → 행 잠금으로 잡을 조회 → 종료 상태면 멱등 no-op, 아니면 결과/에러 컬럼을 채우고 상태 전이. 완료 알림은 STOMP/SSE 없이 `GET /v1/notes/{noteId}/analyses/latest` 폴링으로 처리(이 레포는 이미 종료 이벤트를 DB 폴링으로 reconcile하는 관용구를 씀).

**Tech Stack:** Kotlin, Spring Boot(MVC), Spring Data JPA(Postgres, 비관적 락), Flyway, restdocs-api-spec(openapi3 산출), Kotest(DescribeSpec 단위), JUnit5 + Testcontainers(IT), springmockk + WebMvcTest(DocsTest).

## Global Constraints

- ID는 전부 13자 TSID 문자열. path 변수는 `@Size(min = 13, max = 13)` 검증.
- 모든 public REST 응답은 `AppResponse<T>` envelope. 예외는 `GlobalExceptionHandler`가 `AppResponse.error`로 변환.
- 도메인 예외는 `com.heymoa.common.domain.BaseException` 상속. HTTP 매핑은 `GlobalExceptionHandler` when-branch + `AppErrorType` enum에 등록.
- 신규 endpoint는 DocsTest(restdocs)로 문서화해야 openapi3에 포함됨. 계약 미러 `../../docs/contracts/heymoa-server.openapi.yml`는 손으로 고치지 말고 `./gradlew openapi3` 산출물을 복사.
- 분석 결과 3필드(overview/actionItems/insights)는 markdown **문자열**. 계약(`heymoa-ai.openapi.yml`)은 이미 markdown string으로 갱신됨(docs main).
- 커밋은 자주. 각 태스크 끝에서 커밋. 브랜치: `feature/app-72-분석-callback-수신-결과-영속화-알림` (이미 존재, 설계 문서 커밋됨).
- 테스트 명령: 단일 `./gradlew test --tests "<FQN>"`, 전체 `./gradlew test`.

---

### Task 1: 결과 컬럼 마이그레이션 + 도메인 상태 전이

**Files:**
- Create: `src/main/resources/db/migration/V5__add_analysis_result_columns.sql`
- Modify: `src/main/kotlin/com/heymoa/analysis/domain/AnalysisJob.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/domain/AnalysisJobTest.kt` (기존 파일에 describe 추가)

**Interfaces:**
- Consumes: 기존 `AnalysisJob.create(noteId)`, `AnalysisJobStatus.{PENDING,RUNNING,SUCCEEDED,FAILED}`
- Produces:
  - `AnalysisJob.markSucceeded(overview: String, actionItems: String, insights: String)` — 종료 상태면 no-op, 아니면 3필드 세팅 + status=SUCCEEDED
  - `AnalysisJob.markFailed(code: String, message: String)` — 종료 상태면 no-op, 아니면 errorCode/errorMessage 세팅 + status=FAILED
  - 읽기 프로퍼티: `overview: String?`, `actionItems: String?`, `insights: String?`, `errorCode: String?`, `errorMessage: String?`

- [ ] **Step 1: 마이그레이션 파일 작성**

Create `src/main/resources/db/migration/V5__add_analysis_result_columns.sql`:

```sql
ALTER TABLE analysis_jobs
  ADD COLUMN overview      TEXT,
  ADD COLUMN action_items  TEXT,
  ADD COLUMN insights      TEXT,
  ADD COLUMN error_code    VARCHAR(50),
  ADD COLUMN error_message TEXT;
```

- [ ] **Step 2: 실패하는 단위 테스트 작성**

`AnalysisJobTest.kt`의 최상위 `DescribeSpec({ ... })` 블록 안(기존 `markRunning` describe 아래)에 추가:

```kotlin
        describe("markSucceeded를 호출하면") {
            it("PENDING에서 결과를 채우고 SUCCEEDED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markSucceeded("개요", "- 액션", "- 인사이트")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
                job.overview shouldBe "개요"
                job.actionItems shouldBe "- 액션"
                job.insights shouldBe "- 인사이트"
            }

            it("RUNNING에서도 SUCCEEDED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markRunning()

                job.markSucceeded("개요", "", "")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }

            it("이미 종료 상태면 no-op으로 무시한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markSucceeded("첫 결과", "a", "b")

                job.markSucceeded("두번째 결과", "c", "d")

                job.overview shouldBe "첫 결과"
                job.status shouldBe AnalysisJobStatus.SUCCEEDED
            }
        }

        describe("markFailed를 호출하면") {
            it("에러를 채우고 FAILED로 전이한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")

                job.markFailed("LLM_PROVIDER_ERROR", "provider 오류")

                job.status shouldBe AnalysisJobStatus.FAILED
                job.errorCode shouldBe "LLM_PROVIDER_ERROR"
                job.errorMessage shouldBe "provider 오류"
            }

            it("이미 SUCCEEDED면 no-op으로 무시한다") {
                val job = AnalysisJob.create("0HZX2K7M9Q4AB")
                job.markSucceeded("개요", "", "")

                job.markFailed("X", "무시됨")

                job.status shouldBe AnalysisJobStatus.SUCCEEDED
                job.errorCode shouldBe null
            }
        }
```

- [ ] **Step 3: 테스트 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.domain.AnalysisJobTest"`
Expected: FAIL — `markSucceeded`/`markFailed`/`overview` 등 미해결 참조로 컴파일 에러.

- [ ] **Step 4: 도메인 구현**

`AnalysisJob.kt`에 컬럼 프로퍼티와 메서드 추가. `status` 프로퍼티 선언 아래에 추가:

```kotlin
    @Column(columnDefinition = "TEXT")
    var overview: String? = null
        protected set

    @Column(name = "action_items", columnDefinition = "TEXT")
    var actionItems: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var insights: String? = null
        protected set

    @Column(name = "error_code", length = 50)
    var errorCode: String? = null
        protected set

    @Column(name = "error_message", columnDefinition = "TEXT")
    var errorMessage: String? = null
        protected set
```

기존 `markRunning()` 아래에 추가:

```kotlin
    fun markSucceeded(overview: String, actionItems: String, insights: String) {
        if (isTerminal()) return
        this.overview = overview
        this.actionItems = actionItems
        this.insights = insights
        status = AnalysisJobStatus.SUCCEEDED
    }

    fun markFailed(code: String, message: String) {
        if (isTerminal()) return
        errorCode = code
        errorMessage = message
        status = AnalysisJobStatus.FAILED
    }

    private fun isTerminal(): Boolean =
        status == AnalysisJobStatus.SUCCEEDED || status == AnalysisJobStatus.FAILED
```

- [ ] **Step 5: 테스트 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.domain.AnalysisJobTest"`
Expected: PASS.

- [ ] **Step 6: 커밋**

```bash
git add src/main/resources/db/migration/V5__add_analysis_result_columns.sql \
        src/main/kotlin/com/heymoa/analysis/domain/AnalysisJob.kt \
        src/test/kotlin/com/heymoa/analysis/domain/AnalysisJobTest.kt
git commit -m "feat(analysis): 분석 결과 컬럼 + markSucceeded/markFailed 전이

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>"
```

---

### Task 2: 리포지토리 — 행 잠금 조회 + 최신 잡 조회

**Files:**
- Modify: `src/main/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobJpaRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/analysis/application/AnalysisJobRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobRepositoryImpl.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobRepositoryIT.kt` (create)

**Interfaces:**
- Consumes: Task 1의 `AnalysisJob`
- Produces:
  - `AnalysisJobRepository.findByIdForUpdate(id: String): AnalysisJob?` — 비관적 쓰기 락
  - `AnalysisJobRepository.findLatestByNoteId(noteId: String): AnalysisJob?` — createdAt 내림차순 첫 건

- [ ] **Step 1: 실패하는 영속성 IT 작성**

Create `src/test/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobRepositoryIT.kt`:

```kotlin
package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AnalysisJobRepositoryIT(
    private val repository: AnalysisJobRepository,
) : AbstractIntegrationTest() {
    private val noteId = "0HZX2K7M9Q4AF"

    @Test
    fun `findByIdForUpdate로 잡을 조회한다`() {
        val saved = repository.save(AnalysisJob.create(noteId))

        val found = repository.findByIdForUpdate(requireNotNull(saved.id))

        assertThat(found).isNotNull
        assertThat(found?.noteId).isEqualTo(noteId)
    }

    @Test
    fun `findLatestByNoteId는 가장 최근 잡을 반환한다`() {
        repository.save(AnalysisJob.create(noteId))
        val newer = repository.save(AnalysisJob.create(noteId))

        val latest = repository.findLatestByNoteId(noteId)

        assertThat(latest?.id).isEqualTo(newer.id)
    }

    @Test
    fun `잡이 없으면 findLatestByNoteId는 null을 반환한다`() {
        assertThat(repository.findLatestByNoteId(noteId)).isNull()
    }
}
```

> 참고: `analysis_jobs.note_id`는 `notes(id)` FK. 이 IT는 note row 없이 잡만 저장한다 — FK 제약이 있으면 실패할 수 있으므로, 실패 시 Step 1을 EndMeetingServiceIT처럼 note fixture를 저장하도록 확장한다(workspace/user/member/project/note 저장 후 그 noteId 사용). 우선 단순 버전으로 실행해 FK 위반 여부를 확인.

- [ ] **Step 2: 테스트 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.infra.persistence.AnalysisJobRepositoryIT"`
Expected: FAIL — `findByIdForUpdate`/`findLatestByNoteId` 미해결(컴파일 에러). (또는 FK 위반 — 위 참고대로 fixture 확장.)

- [ ] **Step 3: JPA 리포지토리 메서드 추가**

`AnalysisJobJpaRepository.kt`를 다음으로 교체:

```kotlin
package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, String> {
    fun existsByNoteIdAndStatusIn(noteId: String, statuses: Collection<AnalysisJobStatus>): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from AnalysisJob j where j.id = :id")
    fun findByIdForUpdate(id: String): AnalysisJob?

    fun findTopByNoteIdOrderByCreatedAtDesc(noteId: String): AnalysisJob?
}
```

- [ ] **Step 4: 도메인 리포지토리 인터페이스 확장**

`AnalysisJobRepository.kt`를 다음으로 교체:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob

interface AnalysisJobRepository {
    fun save(job: AnalysisJob): AnalysisJob

    fun findById(id: String): AnalysisJob?

    fun findByIdForUpdate(id: String): AnalysisJob?

    fun findLatestByNoteId(noteId: String): AnalysisJob?

    fun existsActiveByNoteId(noteId: String): Boolean
}
```

- [ ] **Step 5: 구현체 확장**

`AnalysisJobRepositoryImpl.kt`의 `findById` 아래에 추가:

```kotlin
    override fun findByIdForUpdate(id: String): AnalysisJob? = jpaRepository.findByIdForUpdate(id)

    override fun findLatestByNoteId(noteId: String): AnalysisJob? =
        jpaRepository.findTopByNoteIdOrderByCreatedAtDesc(noteId)
```

- [ ] **Step 6: 테스트 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.infra.persistence.AnalysisJobRepositoryIT"`
Expected: PASS.

- [ ] **Step 7: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobJpaRepository.kt \
        src/main/kotlin/com/heymoa/analysis/application/AnalysisJobRepository.kt \
        src/main/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobRepositoryImpl.kt \
        src/test/kotlin/com/heymoa/analysis/infra/persistence/AnalysisJobRepositoryIT.kt
git commit -m "feat(analysis): 행 잠금 조회 + 최신 잡 조회 리포지토리 메서드

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>"
```

---

### Task 3: Callback 수신 (DTO + 서비스 + 컨트롤러 + permitAll)

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisCallbackRequest.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/PersistAnalysisResultService.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/exception/AnalysisJobNotFoundException.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackController.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt:85`
- Test: `src/test/kotlin/com/heymoa/analysis/application/PersistAnalysisResultServiceIT.kt` (create)
- Test: `src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackControllerDocsTest.kt` (create)

**Interfaces:**
- Consumes: Task 1 `markSucceeded`/`markFailed`, Task 2 `findByIdForUpdate`
- Produces:
  - `AnalysisCallbackRequest` (sealed) + `AnalysisSucceededCallback(overview, actionItems, insights)` + `AnalysisFailedCallback(error: AnalysisErrorPayload)` + `AnalysisErrorPayload(code, message)`
  - `PersistAnalysisResultService.invoke(analysisId: String, request: AnalysisCallbackRequest)`
  - `AnalysisJobNotFoundException`
  - endpoint `POST /internal/v1/callbacks/analyses/{analysisId}` → 204
  - `AppErrorType.ANALYSIS_JOB_NOT_FOUND`

- [ ] **Step 1: callback 요청 DTO 작성**

Create `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisCallbackRequest.kt`:

```kotlin
package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "status")
@JsonSubTypes(
    JsonSubTypes.Type(value = AnalysisSucceededCallback::class, name = "SUCCEEDED"),
    JsonSubTypes.Type(value = AnalysisFailedCallback::class, name = "FAILED"),
)
sealed interface AnalysisCallbackRequest

data class AnalysisSucceededCallback(
    val overview: String,
    val actionItems: String,
    val insights: String,
) : AnalysisCallbackRequest

data class AnalysisFailedCallback(
    val error: AnalysisErrorPayload,
) : AnalysisCallbackRequest

data class AnalysisErrorPayload(
    val code: String,
    val message: String,
)
```

- [ ] **Step 2: 예외 + 에러 타입 + 핸들러 매핑 추가**

Create `src/main/kotlin/com/heymoa/analysis/application/exception/AnalysisJobNotFoundException.kt`:

```kotlin
package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class AnalysisJobNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
```

`AppErrorType.kt`의 `// analysis` 블록 끝(ANALYSIS_IN_PROGRESS 아래)에 추가:

```kotlin
    ANALYSIS_JOB_NOT_FOUND(HttpStatus.NOT_FOUND, "분석 잡을 찾을 수 없습니다."),
```

`GlobalExceptionHandler.kt`에 import 추가:

```kotlin
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
```

when-branch(`is AnalysisInProgressException -> ...` 아래)에 추가:

```kotlin
            is AnalysisJobNotFoundException -> AppErrorType.ANALYSIS_JOB_NOT_FOUND
```

- [ ] **Step 3: 실패하는 서비스 IT 작성**

Create `src/test/kotlin/com/heymoa/analysis/application/PersistAnalysisResultServiceIT.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.presentation.api.dto.AnalysisErrorPayload
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PersistAnalysisResultServiceIT(
    private val service: PersistAnalysisResultService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `SUCCEEDED callback을 저장하고 상태를 전이한다`() {
        val job = savePendingJob()

        service(requireNotNull(job.id), AnalysisSucceededCallback("개요", "- 액션", "- 인사이트"))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(saved.overview).isEqualTo("개요")
        assertThat(saved.actionItems).isEqualTo("- 액션")
        assertThat(saved.insights).isEqualTo("- 인사이트")
    }

    @Test
    fun `FAILED callback을 저장하고 상태를 전이한다`() {
        val job = savePendingJob()

        service(requireNotNull(job.id), AnalysisFailedCallback(AnalysisErrorPayload("TIMEOUT", "시간 초과")))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(saved.errorCode).isEqualTo("TIMEOUT")
        assertThat(saved.errorMessage).isEqualTo("시간 초과")
    }

    @Test
    fun `이미 종료된 잡의 중복 callback은 무시한다`() {
        val job = savePendingJob()
        service(requireNotNull(job.id), AnalysisSucceededCallback("첫 결과", "a", "b"))

        service(requireNotNull(job.id), AnalysisSucceededCallback("두번째", "c", "d"))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.overview).isEqualTo("첫 결과")
    }

    @Test
    fun `존재하지 않는 잡이면 예외를 던진다`() {
        assertThatThrownBy {
            service("0000000000000", AnalysisSucceededCallback("x", "y", "z"))
        }.isInstanceOf(AnalysisJobNotFoundException::class.java)
    }

    private fun savePendingJob(): AnalysisJob {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(note.id)))
    }
}
```

- [ ] **Step 4: 테스트 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.PersistAnalysisResultServiceIT"`
Expected: FAIL — `PersistAnalysisResultService` 미해결(컴파일 에러).

- [ ] **Step 5: 서비스 구현**

Create `src/main/kotlin/com/heymoa/analysis/application/PersistAnalysisResultService.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class PersistAnalysisResultService(private val analysisJobRepository: AnalysisJobRepository) {
    @Transactional
    operator fun invoke(analysisId: String, request: AnalysisCallbackRequest) {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: throw AnalysisJobNotFoundException()
        when (request) {
            is AnalysisSucceededCallback -> job.markSucceeded(request.overview, request.actionItems, request.insights)
            is AnalysisFailedCallback -> job.markFailed(request.error.code, request.error.message)
        }
    }
}
```

- [ ] **Step 6: 서비스 IT 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.PersistAnalysisResultServiceIT"`
Expected: PASS.

- [ ] **Step 7: 컨트롤러 + SecurityConfig permitAll**

Create `src/main/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackController.kt`:

```kotlin
package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisCallbackController(private val service: PersistAnalysisResultService) {
    @PostMapping("/internal/v1/callbacks/analyses/{analysisId}")
    fun handle(
        @PathVariable @Size(min = 13, max = 13) analysisId: String,
        @RequestBody request: AnalysisCallbackRequest,
    ): ResponseEntity<Unit> {
        service(analysisId, request)
        return ResponseEntity.noContent().build()
    }
}
```

`SecurityConfig.kt`의 `authorizeHttpRequests { ... }` 블록에서 `authorize(anyRequest, authenticated)` **바로 위**에 추가:

```kotlin
                authorize("/internal/**", permitAll)
```

- [ ] **Step 8: 실패하는 DocsTest 작성**

Create `src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackControllerDocsTest.kt`:

```kotlin
package com.heymoa.analysis.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(AnalysisCallbackController::class)
class AnalysisCallbackControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var service: PersistAnalysisResultService

    @Test
    fun `성공 callback을 수신한다`() {
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        val body = """
            {"status":"SUCCEEDED","overview":"# 개요","actionItems":"- 액션","insights":"- 인사이트"}
        """.trimIndent()

        mockMvc.perform(
            post("/internal/v1/callbacks/analyses/{analysisId}", DocsFixtures.ANALYSIS_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "analysisCallback_Succeeded",
                    resourceDetails = resourceDetails()
                        .tag("AnalysisCallback")
                        .summary("분석 결과 callback (성공)")
                        .description("heymoa-ai가 분석 완료 시 결과를 전송한다.")
                        .requestSchema(Schema("AnalysisSucceededCallback")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID)),
                        requestFields(
                            fieldWithPath("status").type(JsonFieldType.STRING).description("SUCCEEDED"),
                            fieldWithPath("overview").type(JsonFieldType.STRING).description("회의 개요 (markdown)"),
                            fieldWithPath("actionItems").type(JsonFieldType.STRING).description("action item 목록 (markdown)"),
                            fieldWithPath("insights").type(JsonFieldType.STRING).description("insight 목록 (markdown)"),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { service(DocsFixtures.ANALYSIS_ID, any()) }
    }

    @Test
    fun `실패 callback을 수신한다`() {
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        val body = """
            {"status":"FAILED","error":{"code":"TIMEOUT","message":"시간 초과"}}
        """.trimIndent()

        mockMvc.perform(
            post("/internal/v1/callbacks/analyses/{analysisId}", DocsFixtures.ANALYSIS_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "analysisCallback_Failed",
                    resourceDetails = resourceDetails()
                        .tag("AnalysisCallback")
                        .summary("분석 결과 callback (실패)")
                        .description("heymoa-ai가 분석 실패 시 구조화 에러를 전송한다.")
                        .requestSchema(Schema("AnalysisFailedCallback")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID)),
                        requestFields(
                            fieldWithPath("status").type(JsonFieldType.STRING).description("FAILED"),
                            fieldWithPath("error.code").type(JsonFieldType.STRING).description("기계 판독용 에러 코드"),
                            fieldWithPath("error.message").type(JsonFieldType.STRING).description("에러 메시지"),
                        ),
                    ),
                ),
            )
    }
}
```

> 이 DocsTest는 `@WithMockMember` 없이 204를 받는다. `AbstractWebTest`가 실제 `SecurityConfig`를 import하므로, 통과 자체가 `/internal/**` permitAll이 적용됨을 증명한다(무인증 통과 검증).

- [ ] **Step 9: DocsTest 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.presentation.api.AnalysisCallbackControllerDocsTest"`
Expected: PASS (2 테스트, 204).

- [ ] **Step 10: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisCallbackRequest.kt \
        src/main/kotlin/com/heymoa/analysis/application/PersistAnalysisResultService.kt \
        src/main/kotlin/com/heymoa/analysis/application/exception/AnalysisJobNotFoundException.kt \
        src/main/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackController.kt \
        src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt \
        src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt \
        src/main/kotlin/com/heymoa/common/presentation/api/security/SecurityConfig.kt \
        src/test/kotlin/com/heymoa/analysis/application/PersistAnalysisResultServiceIT.kt \
        src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisCallbackControllerDocsTest.kt
git commit -m "feat(analysis): 분석 결과 callback 수신 endpoint + 영속화

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>"
```

---

### Task 4: 최신 분석 조회 endpoint (폴링 대상)

**Files:**
- Create: `src/main/kotlin/com/heymoa/analysis/application/dto/AnalysisResultView.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/application/GetLatestAnalysisService.kt`
- Create: `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisResultResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/analysis/presentation/api/AnalysisController.kt`
- Test: `src/test/kotlin/com/heymoa/analysis/application/GetLatestAnalysisServiceIT.kt` (create)
- Test: `src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisControllerDocsTest.kt` (기존 파일 확장)

**Interfaces:**
- Consumes: Task 2 `findLatestByNoteId`, `NoteAccessHandler.requireNoteMember`, Task 3 `AnalysisJobNotFoundException`
- Produces:
  - `AnalysisResultView(analysisId, noteId, status, overview?, actionItems?, insights?, errorCode?, errorMessage?)`
  - `GetLatestAnalysisService.invoke(userId: String, noteId: String): AnalysisResultView`
  - endpoint `GET /v1/notes/{noteId}/analyses/latest` → `AppResponse<AnalysisResultResponse>`

- [ ] **Step 1: application view + response DTO 작성**

Create `src/main/kotlin/com/heymoa/analysis/application/dto/AnalysisResultView.kt`:

```kotlin
package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisResultView(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val overview: String?,
    val actionItems: String?,
    val insights: String?,
    val errorCode: String?,
    val errorMessage: String?,
) {
    companion object {
        fun from(job: AnalysisJob): AnalysisResultView = AnalysisResultView(
            analysisId = requireNotNull(job.id) { "저장된 분석 잡 ID가 없습니다." },
            noteId = job.noteId,
            status = job.status,
            overview = job.overview,
            actionItems = job.actionItems,
            insights = job.insights,
            errorCode = job.errorCode,
            errorMessage = job.errorMessage,
        )
    }
}
```

Create `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisResultResponse.kt`:

```kotlin
package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.domain.AnalysisJobStatus

data class AnalysisResultResponse(
    val analysisId: String,
    val noteId: String,
    val status: AnalysisJobStatus,
    val overview: String?,
    val actionItems: String?,
    val insights: String?,
    val errorCode: String?,
    val errorMessage: String?,
) {
    companion object {
        fun from(view: AnalysisResultView): AnalysisResultResponse = AnalysisResultResponse(
            analysisId = view.analysisId,
            noteId = view.noteId,
            status = view.status,
            overview = view.overview,
            actionItems = view.actionItems,
            insights = view.insights,
            errorCode = view.errorCode,
            errorMessage = view.errorMessage,
        )
    }
}
```

- [ ] **Step 2: 실패하는 서비스 IT 작성**

Create `src/test/kotlin/com/heymoa/analysis/application/GetLatestAnalysisServiceIT.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class GetLatestAnalysisServiceIT(
    private val service: GetLatestAnalysisService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `PENDING 잡은 결과 필드가 null이다`() {
        val f = saveFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(f.note.id)))

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(view.overview).isNull()
    }

    @Test
    fun `SUCCEEDED 잡은 markdown 결과를 반환한다`() {
        val f = saveFixture()
        val job = AnalysisJob.create(requireNotNull(f.note.id))
        job.markSucceeded("# 개요", "- 액션", "- 인사이트")
        analysisJobJpaRepository.saveAndFlush(job)

        val view = service(requireNotNull(f.user.id), requireNotNull(f.note.id))

        assertThat(view.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        assertThat(view.overview).isEqualTo("# 개요")
        assertThat(view.actionItems).isEqualTo("- 액션")
    }

    @Test
    fun `분석 이력이 없으면 예외를 던진다`() {
        val f = saveFixture()

        assertThatThrownBy { service(requireNotNull(f.user.id), requireNotNull(f.note.id)) }
            .isInstanceOf(AnalysisJobNotFoundException::class.java)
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

- [ ] **Step 3: 테스트 실패 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.GetLatestAnalysisServiceIT"`
Expected: FAIL — `GetLatestAnalysisService` 미해결(컴파일 에러).

- [ ] **Step 4: 서비스 구현**

Create `src/main/kotlin/com/heymoa/analysis/application/GetLatestAnalysisService.kt`:

```kotlin
package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetLatestAnalysisService(
    private val noteAccessHandler: NoteAccessHandler,
    private val analysisJobRepository: AnalysisJobRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): AnalysisResultView {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val job = analysisJobRepository.findLatestByNoteId(noteId) ?: throw AnalysisJobNotFoundException()
        return AnalysisResultView.from(job)
    }
}
```

- [ ] **Step 5: 서비스 IT 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.application.GetLatestAnalysisServiceIT"`
Expected: PASS.

- [ ] **Step 6: 컨트롤러에 GET 추가**

`AnalysisController.kt`를 다음으로 교체:

```kotlin
package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.AnalysisDispatchHandler
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.RequestAnalysisService
import com.heymoa.analysis.presentation.api.dto.AnalysisResponse
import com.heymoa.analysis.presentation.api.dto.AnalysisResultResponse
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class AnalysisController(
    private val endMeetingService: EndMeetingService,
    private val requestAnalysisService: RequestAnalysisService,
    private val analysisDispatchHandler: AnalysisDispatchHandler,
    private val getLatestAnalysisService: GetLatestAnalysisService,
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

    @GetMapping("/v1/notes/{noteId}/analyses/latest")
    fun getLatestAnalysis(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<AnalysisResultResponse>> {
        val view = getLatestAnalysisService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(AnalysisResultResponse.from(view)))
    }
}
```

- [ ] **Step 7: DocsTest 확장 (실패 확인 포함)**

`AnalysisControllerDocsTest.kt`에 다음을 반영한다.

import 추가:

```kotlin
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.dto.AnalysisResultView
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
```

MockkBean 추가(기존 `analysisDispatchHandler` 아래):

```kotlin
    @MockkBean
    private lateinit var getLatestAnalysisService: GetLatestAnalysisService
```

테스트 메서드 추가(클래스 내부, 기존 테스트들 아래):

```kotlin
    @Test
    @WithMockMember
    fun `최신 분석 결과를 조회한다`() {
        every { getLatestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns succeededView()

        mockMvc.perform(get("/v1/notes/{noteId}/analyses/latest", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.data.overview").value("# 개요"))
            .andDo(
                document(
                    identifier = "getLatestAnalysis_Success",
                    resourceDetails = analysisResource(
                        "최신 분석 조회",
                        "노트의 최신 분석 잡 상태·결과를 조회한다 (프론트 폴링 대상).",
                        responseSchema = "AnalysisResultResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *analysisResultResponseFields("data").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getLatestAnalysisService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) }
    }

    @Test
    @WithMockMember
    fun `분석 이력이 없으면 404를 응답한다`() {
        every { getLatestAnalysisService(any(), any()) } throws AnalysisJobNotFoundException()

        mockMvc.perform(get("/v1/notes/{noteId}/analyses/latest", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("ANALYSIS_JOB_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getLatestAnalysis_NotFound",
                    resourceDetails = analysisResource(
                        "최신 분석 조회",
                        "노트의 최신 분석 잡 상태·결과를 조회한다 (프론트 폴링 대상).",
                        responseSchema = "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }
```

helper 메서드 추가(클래스 내부, 기존 `analysisResponseFields` 아래):

```kotlin
    private fun analysisResultResponseFields(prefix: String) = listOf(
        tsidField("$prefix.analysisId", "분석 잡의 13자리 TSID", DocsFixtures.ANALYSIS_ID),
        tsidField("$prefix.noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID),
        fieldWithPath("$prefix.status")
            .description("분석 잡 상태")
            .docsField(
                JsonFieldType.STRING,
                example = "SUCCEEDED",
                enumValues = AnalysisJobStatus.entries.map { it.name },
            ),
        fieldWithPath("$prefix.overview").type(JsonFieldType.STRING).optional().description("회의 개요 (markdown, 미완료 시 null)"),
        fieldWithPath("$prefix.actionItems").type(JsonFieldType.STRING).optional().description("action item (markdown, 미완료 시 null)"),
        fieldWithPath("$prefix.insights").type(JsonFieldType.STRING).optional().description("insight (markdown, 미완료 시 null)"),
        fieldWithPath("$prefix.errorCode").type(JsonFieldType.STRING).optional().description("에러 코드 (FAILED일 때)"),
        fieldWithPath("$prefix.errorMessage").type(JsonFieldType.STRING).optional().description("에러 메시지 (FAILED일 때)"),
    )

    private fun succeededView() = AnalysisResultView(
        DocsFixtures.ANALYSIS_ID,
        DocsFixtures.NOTE_ID,
        AnalysisJobStatus.SUCCEEDED,
        overview = "# 개요",
        actionItems = "- 액션",
        insights = "- 인사이트",
        errorCode = null,
        errorMessage = null,
    )
```

- [ ] **Step 8: DocsTest 통과 확인**

Run: `./gradlew test --tests "com.heymoa.analysis.presentation.api.AnalysisControllerDocsTest"`
Expected: PASS (기존 + 신규 2개).

- [ ] **Step 9: 커밋**

```bash
git add src/main/kotlin/com/heymoa/analysis/application/dto/AnalysisResultView.kt \
        src/main/kotlin/com/heymoa/analysis/application/GetLatestAnalysisService.kt \
        src/main/kotlin/com/heymoa/analysis/presentation/api/dto/AnalysisResultResponse.kt \
        src/main/kotlin/com/heymoa/analysis/presentation/api/AnalysisController.kt \
        src/test/kotlin/com/heymoa/analysis/application/GetLatestAnalysisServiceIT.kt \
        src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisControllerDocsTest.kt
git commit -m "feat(analysis): 최신 분석 조회 endpoint (폴링 대상)

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>"
```

---

### Task 5: 전체 스위트 + openapi3 산출 + 계약 미러 갱신

**Files:**
- Modify: `openapi3.yml` (빌드 산출 복사본, 루트)
- Modify: `../docs/contracts/heymoa-server.openapi.yml` (계약 미러 — heymoa 워크스페이스 기준 `docs/contracts/`)

**Interfaces:**
- Consumes: Task 3·4의 신규 endpoint DocsTest 스니펫
- Produces: 갱신된 openapi3 산출물(신규 2개 endpoint 포함)

- [ ] **Step 1: 전체 테스트 통과 확인**

Run: `./gradlew test`
Expected: PASS (전체 green). 실패 시 해당 태스크로 돌아가 수정.

- [ ] **Step 2: openapi3 산출**

Run: `./gradlew openapi3`
Expected: BUILD SUCCESSFUL. `build/api-spec/openapi3.yml`에 `/internal/v1/callbacks/analyses/{analysisId}`와 `/v1/notes/{noteId}/analyses/latest`가 포함됨.

- [ ] **Step 3: 산출물을 루트 + 계약 미러로 복사**

```bash
cp build/api-spec/openapi3.yml openapi3.yml
```

계약 미러는 heymoa-server 상위의 `docs/contracts/`에 있다. 미러 파일 상단 2줄(생성 안내 주석 `# ...`, `---` 구분선)은 보존하고 그 아래 openapi 본문만 교체한다. 안전하게: 기존 헤더를 추출해 새 본문과 합친다.

```bash
MIRROR=../docs/contracts/heymoa-server.openapi.yml
head -4 "$MIRROR" > /tmp/app72-mirror-head.txt   # 주석 2줄 + '---' + '---'
{ cat /tmp/app72-mirror-head.txt; tail -n +5 build/api-spec/openapi3.yml; } > /tmp/app72-mirror.yml
mv /tmp/app72-mirror.yml "$MIRROR"
```

> 주의: 위 `head -4`는 현재 미러 헤더가 `# 주석 / # 주석 / --- / ---` 4줄임을 전제한다(Task 사전 조사에서 확인됨). 실행 전 `head -6 "$MIRROR"`로 헤더 경계를 눈으로 확인하고, openapi 본문이 `openapi: "3.0.1"` 부터 시작하도록 자른다.

- [ ] **Step 4: 미러 diff 확인**

Run: `cd .. && git -C docs diff --stat contracts/heymoa-server.openapi.yml`
Expected: 신규 2개 endpoint 경로가 추가된 diff. 그 외 대량 변경이 있으면 헤더 절단이 잘못된 것 — Step 3 재수행.

- [ ] **Step 5: 커밋 (heymoa-server 루트 openapi)**

```bash
git add openapi3.yml
git commit -m "chore(analysis): openapi3 산출물 갱신 (callback + latest endpoint)

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>"
```

- [ ] **Step 6: 커밋 (docs 계약 미러)**

```bash
git -C ../docs add contracts/heymoa-server.openapi.yml
git -C ../docs commit -m "[APP-72] 서버 계약 미러 갱신 (분석 callback + latest endpoint)

Co-Authored-By: Claude Fable 5 <noreply@anthropic.com>"
```

- [ ] **Step 7: (선택) push**

브랜치를 원격에 반영하려면:

```bash
git push
git -C ../docs push origin main
```

---

## Self-Review

**1. Spec coverage** — 스펙 각 항목 대응:
- 계약 markdown 단순화 → 이미 docs main에 반영됨(사전 작업). 서버 미러는 Task 5에서 갱신.
- V5 마이그레이션(5개 컬럼) → Task 1 Step 1.
- `markSucceeded`/`markFailed` + 종료 상태 no-op → Task 1.
- 행 잠금 `findByIdForUpdate` + `findLatestByNoteId` → Task 2.
- callback endpoint 204 + discriminator 역직렬화 + 멱등 + 미존재 404 → Task 3.
- `/internal/**` permitAll + 무인증 통과 검증 → Task 3 Step 7·8.
- GET latest(폴링) + PENDING null/SUCCEEDED markdown/이력없음 404 → Task 4.
- DocsTest openapi3 산출 + 계약 미러 → Task 3·4 DocsTest, Task 5.
- 단위/IT 테스트 전 범위 → Task 1(단위), 2·3·4(IT), 3·4(DocsTest).

**2. Placeholder scan** — TBD/TODO/"적절히 처리" 없음. 모든 코드 스텝에 실제 코드 포함. Task 5 Step 3의 헤더 절단만 실행 시 육안 확인 요구(파일 상태 의존이라 의도적).

**3. Type consistency** — `markSucceeded(overview, actionItems, insights)`/`markFailed(code, message)` 시그니처가 Task 1 정의 ↔ Task 3 호출 일치. `AnalysisResultView`/`AnalysisResultResponse` 8필드 동일. `findLatestByNoteId`(도메인 인터페이스) ↔ `findTopByNoteIdOrderByCreatedAtDesc`(JPA 파생 쿼리) 매핑은 Impl에서 연결. `AnalysisJobNotFoundException` → `ANALYSIS_JOB_NOT_FOUND` 매핑 Task 3에서 1회 등록, Task 4 재사용.

## 범위 제외 (이 계획에 없음)

- 워치독(APP-73), 웹 UI 렌더(APP-70), AI 파이프라인(APP-75)
- 즉시 push 알림(SSE/STOMP)
- action item 정규화(추적·assignee 구조)
- 서비스 간 인증(mTLS/시크릿 헤더)
