# APP-106 개인 챗봇 활성 세션 + 컨텍스트 스코프 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 개인 AgentChat에 scope(WORKSPACE/NOTE)·workspace_id·active를 추가해 "스코프 대상별 활성 세션 1개" 모델을 구현하고, AI 중계 payload에 scope·workspaceId·noteId·requestedBy를 전달한다.

**Architecture:** 활성 유일성은 Postgres partial unique index가 강제하고, 생성 서비스는 같은 대상의 활성 세션을 비활성 전환 후 삽입한다(경합은 DataIntegrityViolation 1회 재시도). workspace_id는 note scope에서도 항상 저장해 크리덴셜·AI payload가 chat.workspaceId 하나로 통한다 — 단 응답 계약은 scope=note면 workspaceId null.

**Tech Stack:** Kotlin Spring Boot, Flyway(V10), Spring Data JPA, Kotest/JUnit5, REST Docs(restdocs-api-spec)

## Global Constraints

- spec: `docs/superpowers/specs/2026-07-22-app-106-personal-chat-scope-design.md`
- 계약: `docs/contracts/heymoa-server.v2-draft.openapi.yml`(createAgentChat·getActiveAgentChat), `docs/contracts/heymoa-ai.openapi.yml`(AgentChatMessageRequest)
- 루트 `AGENTS.md` 준수 (Service→Handler→Repo, QueryDao, TSID, 한글 테스트명). DocsTest 전 `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 필독
- 커밋 전 `./gradlew spotlessApply` 후 `spotlessCheck` 통과. 커밋 제목 conventional prefix + 한글
- 비멤버는 404 (존재 은닉): workspace → `WorkspaceNotFoundException`, note → 기존 `NoteAccessHandler` 의미론
- tool_credentials 로그·DB 저장 금지 (기존 마스킹 유지)

---

### Task 1: 도메인 확장 + V10 마이그레이션

**Files:**
- Create: `src/main/kotlin/com/heymoa/agentchat/domain/AgentChatScope.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/domain/AgentChat.kt` (전면 재작성 수준)
- Create: `src/main/resources/db/migration/V10__agent_chat_scope.sql`
- Test: `src/test/kotlin/com/heymoa/agentchat/domain/AgentChatTest.kt` (신규)

**Interfaces:**
- Produces: `AgentChatScope { WORKSPACE, NOTE }`,
  `AgentChat.createWorkspaceScope(userId, workspaceId, title): AgentChat`,
  `AgentChat.createNoteScope(userId, workspaceId, noteId, title): AgentChat`,
  `AgentChat.deactivate()`, 프로퍼티 `scope: AgentChatScope`, `workspaceId: String`, `noteId: String?`, `active: Boolean`(초기 true)

- [ ] **Step 1: 도메인 단위 테스트 작성 (실패 확인)**

`AgentChatTest.kt` (Kotest DescribeSpec):

```kotlin
package com.heymoa.agentchat.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class AgentChatTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AB"
        val workspaceId = "0HZX2K7M9Q4AA"
        val noteId = "0HZX2K7M9Q4AF"

        describe("워크스페이스 스코프 생성은") {
            it("noteId 없이 활성 상태로 생성된다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, "질문")
                chat.scope shouldBe AgentChatScope.WORKSPACE
                chat.workspaceId shouldBe workspaceId
                chat.noteId shouldBe null
                chat.active shouldBe true
            }
        }

        describe("노트 스코프 생성은") {
            it("workspaceId와 noteId를 함께 저장한다") {
                val chat = AgentChat.createNoteScope(userId, workspaceId, noteId, null)
                chat.scope shouldBe AgentChatScope.NOTE
                chat.workspaceId shouldBe workspaceId
                chat.noteId shouldBe noteId
            }

            it("13자리가 아닌 noteId를 거부한다") {
                shouldThrow<IllegalArgumentException> { AgentChat.createNoteScope(userId, workspaceId, "short", null) }
            }
        }

        describe("deactivate는") {
            it("활성 플래그를 끈다") {
                val chat = AgentChat.createWorkspaceScope(userId, workspaceId, null)
                chat.deactivate()
                chat.active shouldBe false
            }
        }
    })
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests "com.heymoa.agentchat.domain.AgentChatTest"` → 컴파일 에러(createWorkspaceScope 없음)

- [ ] **Step 3: 도메인 구현**

`AgentChatScope.kt`:
```kotlin
package com.heymoa.agentchat.domain

enum class AgentChatScope {
    WORKSPACE,
    NOTE,
}
```

`AgentChat.kt` — 기존 파일을 다음으로 교체 (title 정규화 로직은 기존 그대로 유지):
```kotlin
package com.heymoa.agentchat.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "agent_chats")
class AgentChat private constructor(
    @Column(name = "user_id", length = 13, nullable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val scope: AgentChatScope,
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
    @Column(name = "note_id", length = 13)
    val noteId: String?,
    title: String?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = MAX_TITLE_LENGTH, nullable = false)
    var title: String = normalizeTitle(title)
        protected set

    /** 대상별 활성 세션 표시 — 새 대화 시작 시 같은 대상의 기존 세션만 false로 전환된다. */
    @Column(nullable = false)
    var active: Boolean = true
        protected set

    init {
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
        when (scope) {
            AgentChatScope.NOTE -> require(noteId != null && noteId.length == 13) { "노트 ID는 13자리여야 합니다." }
            AgentChatScope.WORKSPACE -> require(noteId == null) { "워크스페이스 스코프는 노트를 가질 수 없습니다." }
        }
    }

    fun updateTitle(title: String?) {
        this.title = normalizeTitle(title)
    }

    fun deactivate() {
        active = false
    }

    companion object {
        const val MAX_TITLE_LENGTH = 200
        private const val DEFAULT_TITLE = "새 대화"

        fun createWorkspaceScope(userId: String, workspaceId: String, title: String?): AgentChat =
            AgentChat(userId, AgentChatScope.WORKSPACE, workspaceId, null, title)

        fun createNoteScope(userId: String, workspaceId: String, noteId: String, title: String?): AgentChat =
            AgentChat(userId, AgentChatScope.NOTE, workspaceId, noteId, title)

        private fun normalizeTitle(value: String?): String {
            val trimmed = value?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT_TITLE
            require(trimmed.length <= MAX_TITLE_LENGTH) { "대화 제목은 ${MAX_TITLE_LENGTH}자 이하여야 합니다." }
            return trimmed
        }
    }
}
```

주의: 기존 `AgentChat.create(userId, noteId, title)` 호출부가 컴파일 깨진다 — 이 태스크에서는 **도메인·마이그레이션·도메인 테스트만** 완성하고, 호출부(서비스·테스트)는 Task 2~4가 수정한다. 이 태스크의 커밋은 `compileKotlin` 실패 상태로 남기지 말 것 — 대신 호출부를 **임시로 컴파일만 되게** 최소 수정한다: `CreateAgentChatService`의 `AgentChat.create(...)` 호출을 `AgentChat.createNoteScope(...)`로 바꾸지 말고, 아래 Task 2의 서비스 재작성을 이 태스크에 포함하지 않기 위해 기존 호출부는 이렇게만 바꾼다:

`CreateAgentChatService.invoke` 내부 (Task 2에서 재작성됨 — 임시):
```kotlin
// V10 이후 임시 브릿지: noteId 필수 경로만 동작. Task 2에서 scope 분기로 재작성된다.
val note = command.noteId?.let { noteAccessHandler.requireNoteMember(userId, it) }
    ?: throw IllegalArgumentException("scope 재작성 전 임시로 noteId가 필요합니다.")
val project = requireNotNull(projectRepository.findById(note.projectId))
val chat = agentChatRepository.save(
    AgentChat.createNoteScope(userId, requireNotNull(project.workspaceId), command.noteId, command.title),
)
```
(`ProjectRepository` 주입 추가: `com.heymoa.project.application.ProjectRepository`)

`RelayAgentChatMessageServiceIT`의 `saveChat(userId, noteId=null)` 케이스 등 기존 테스트가 깨지면 **이 태스크에서 noteId 필수로 바꿔 통과시키고**, Task 4가 재정리한다.

`V10__agent_chat_scope.sql`:
```sql
-- APP-106: 개인 챗봇 scope/활성 세션 모델. note 없는 기존 채팅은 워크스페이스를 알 수 없어 삭제(프리릴리즈 결정).
DELETE FROM agent_chat_messages
 WHERE chat_id IN (SELECT id FROM agent_chats WHERE note_id IS NULL);
DELETE FROM agent_chats WHERE note_id IS NULL;

ALTER TABLE agent_chats
  ADD COLUMN scope        VARCHAR(20),
  ADD COLUMN workspace_id VARCHAR(13),
  ADD COLUMN active       BOOLEAN;

UPDATE agent_chats
   SET scope = 'NOTE',
       workspace_id = p.workspace_id
  FROM notes n
  JOIN projects p ON p.id = n.project_id
 WHERE agent_chats.note_id = n.id;

-- 대상(user, note)별 최신 1건만 활성으로 남긴다
UPDATE agent_chats c
   SET active = (c.id = (
     SELECT c2.id FROM agent_chats c2
      WHERE c2.user_id = c.user_id AND c2.note_id = c.note_id
      ORDER BY c2.created_at DESC, c2.id DESC
      LIMIT 1
   ));

ALTER TABLE agent_chats
  ALTER COLUMN scope SET NOT NULL,
  ALTER COLUMN workspace_id SET NOT NULL,
  ALTER COLUMN active SET NOT NULL;

ALTER TABLE agent_chats
  ADD CONSTRAINT fk_agent_chats_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id);

CREATE UNIQUE INDEX uq_agent_chats_active_workspace
  ON agent_chats (user_id, workspace_id)
  WHERE active AND scope = 'WORKSPACE';
CREATE UNIQUE INDEX uq_agent_chats_active_note
  ON agent_chats (user_id, note_id)
  WHERE active AND scope = 'NOTE';
```

- [ ] **Step 4: 전체 컴파일·기존 테스트 통과 확인** — `./gradlew spotlessApply && ./gradlew build -q` → BUILD SUCCESSFUL
- [ ] **Step 5: 커밋** — `git add -A && git commit -m "feat: agent_chats에 scope·workspace_id·active 도입 (V10)"`

---

### Task 2: 생성 서비스 scope 분기 + 활성 세션 전환

**Files:**
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/dto/CreateAgentChatCommand.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/dto/AgentChatResult.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/CreateAgentChatService.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/AgentChatRepository.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/infra/persistence/AgentChatJpaRepository.kt`, `AgentChatRepositoryImpl.kt`
- Test: `src/test/kotlin/com/heymoa/agentchat/application/CreateAgentChatServiceIT.kt` (기존 갱신)

**Interfaces:**
- Consumes: Task 1의 `AgentChat.createWorkspaceScope/createNoteScope`, `deactivate()`, `AgentChatScope`
- Produces:
  ```kotlin
  data class CreateAgentChatCommand(
      val scope: AgentChatScope, val workspaceId: String?, val noteId: String?, val title: String?)
  data class AgentChatResult(
      val chatId: String, val scope: AgentChatScope, val workspaceId: String,
      val noteId: String?, val title: String, val createdAt: Instant) // from(chat) 유지
  // AgentChatRepository 추가 메서드
  fun findActiveByUserIdAndWorkspaceId(userId: String, workspaceId: String): AgentChat? // scope=WORKSPACE
  fun findActiveByUserIdAndNoteId(userId: String, noteId: String): AgentChat?           // scope=NOTE
  ```
  `CreateAgentChatService.invoke(userId, command): AgentChatResult` — scope 분기 검증·도출·전환·저장

- [ ] **Step 1: IT 작성 (실패 확인)** — `CreateAgentChatServiceIT`를 다음 케이스로 재작성:

```kotlin
package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CreateAgentChatServiceIT(
    private val service: CreateAgentChatService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = saveMemberWithNote(
        workspaceJpaRepository, userJpaRepository, memberJpaRepository, projectJpaRepository, noteJpaRepository)

    @Test
    fun `새 대화 시작은 같은 대상의 기존 활성 세션만 비활성 전환한다`() {
        val f = fixture()
        val workspaceChat = service(f.userId, CreateAgentChatCommand(AgentChatScope.WORKSPACE, f.workspaceId, null, null))
        val noteChat = service(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))
        val secondNoteChat = service(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))

        val rows = agentChatJpaRepository.findAll().associateBy { it.id }
        assertThat(rows.getValue(workspaceChat.chatId).active).isTrue() // 다른 대상 무영향
        assertThat(rows.getValue(noteChat.chatId).active).isFalse()    // 같은 대상만 전환
        assertThat(rows.getValue(secondNoteChat.chatId).active).isTrue()
        assertThat(secondNoteChat.workspaceId).isEqualTo(f.workspaceId) // note scope도 workspace 저장
    }

    @Test
    fun `워크스페이스 비멤버는 세션을 만들 수 없다`() {
        val f = fixture()
        val outsider = fixture()
        assertThatThrownBy {
            service(outsider.userId, CreateAgentChatCommand(AgentChatScope.WORKSPACE, f.workspaceId, null, null))
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `scope와 대상 식별자가 어긋나면 거부한다`() {
        val f = fixture()
        assertThatThrownBy {
            service(f.userId, CreateAgentChatCommand(AgentChatScope.WORKSPACE, null, null, null))
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            service(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, null, null))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
```

- [ ] **Step 2: 실패 확인** — `./gradlew test --tests "com.heymoa.agentchat.application.CreateAgentChatServiceIT"` → 컴파일 실패
- [ ] **Step 3: 구현**

`CreateAgentChatCommand.kt` / `AgentChatResult.kt` — Interfaces 블록 시그니처대로. `AgentChatResult.from`:
```kotlin
fun from(chat: AgentChat): AgentChatResult = AgentChatResult(
    chatId = requireNotNull(chat.id) { "저장된 채팅 ID가 없습니다." },
    scope = chat.scope,
    workspaceId = chat.workspaceId,
    noteId = chat.noteId,
    title = chat.title,
    createdAt = chat.createdAt,
)
```

`AgentChatJpaRepository` 추가 (Impl은 위임):
```kotlin
fun findByUserIdAndWorkspaceIdAndScopeAndActiveIsTrue(
    userId: String, workspaceId: String, scope: AgentChatScope): AgentChat?

fun findByUserIdAndNoteIdAndScopeAndActiveIsTrue(
    userId: String, noteId: String, scope: AgentChatScope): AgentChat?
```
`AgentChatRepository`에는 `findActiveByUserIdAndWorkspaceId`/`findActiveByUserIdAndNoteId`로 노출 (scope는 Impl에서 각각 WORKSPACE/NOTE 고정).

`CreateAgentChatService.kt` 전체:
```kotlin
package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Service
class CreateAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
) {
    operator fun invoke(userId: String, command: CreateAgentChatCommand): AgentChatResult = try {
        createInTransaction(userId, command)
    } catch (e: DataIntegrityViolationException) {
        // 같은 대상 동시 생성 경합: 둘 다 기존 활성을 전환하고 삽입해 partial unique index에 걸린 경우.
        // 재시도하면 먼저 들어간 세션이 전환 대상으로 잡혀 성공한다.
        createInTransaction(userId, command)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    protected fun createInTransaction(userId: String, command: CreateAgentChatCommand): AgentChatResult {
        val chat = when (command.scope) {
            AgentChatScope.WORKSPACE -> {
                val workspaceId = requireNotNull(command.workspaceId) { "workspace 스코프는 workspaceId가 필요합니다." }
                workspaceAccessHandler.requireMember(workspaceId, userId)
                agentChatRepository.findActiveByUserIdAndWorkspaceId(userId, workspaceId)?.deactivate()
                AgentChat.createWorkspaceScope(userId, workspaceId, command.title)
            }
            AgentChatScope.NOTE -> {
                val noteId = requireNotNull(command.noteId) { "note 스코프는 noteId가 필요합니다." }
                val note = noteAccessHandler.requireNoteMember(userId, noteId)
                val project = projectRepository.findById(note.projectId) ?: throw ProjectNotFoundException()
                agentChatRepository.findActiveByUserIdAndNoteId(userId, noteId)?.deactivate()
                AgentChat.createNoteScope(userId, project.workspaceId, noteId, command.title)
            }
        }
        return AgentChatResult.from(agentChatRepository.save(chat))
    }
}
```
주의: self-invocation으로 `@Transactional`이 무시되지 않도록 — 같은 클래스 내 protected 호출은 프록시를 안 탄다. **`createInTransaction`을 별도 `CreateAgentChatHandler`(@Component, @Transactional)로 분리**해 Service가 재시도만 담당하게 한다 (AGENTS.md Handler 규칙과도 부합). 시그니처: `CreateAgentChatHandler.create(userId, command): AgentChatResult`.

- [ ] **Step 4: 통과 확인** — `./gradlew test --tests "com.heymoa.agentchat.application.CreateAgentChatServiceIT"` → PASS
- [ ] **Step 5: 커밋** — `git commit -m "feat: 개인 챗봇 생성 scope 분기 + 대상별 활성 세션 전환"`

---

### Task 3: 활성 세션 조회 서비스

**Files:**
- Create: `src/main/kotlin/com/heymoa/agentchat/application/GetActiveAgentChatService.kt`
- Create: `src/main/kotlin/com/heymoa/agentchat/application/dto/GetActiveAgentChatQuery.kt`
- Test: `src/test/kotlin/com/heymoa/agentchat/application/GetActiveAgentChatServiceIT.kt`

**Interfaces:**
- Consumes: Task 2의 `AgentChatRepository.findActiveByUserIdAndWorkspaceId/NoteId`, `AgentChatResult`, `CreateAgentChatService`
- Produces:
  ```kotlin
  data class GetActiveAgentChatQuery(val scope: AgentChatScope, val workspaceId: String?, val noteId: String?)
  // GetActiveAgentChatService.invoke(userId, query): AgentChatResult?  — 없으면 null
  ```

- [ ] **Step 1: IT 작성 (실패 확인)**

```kotlin
package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.application.dto.GetActiveAgentChatQuery
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class GetActiveAgentChatServiceIT(
    private val service: GetActiveAgentChatService,
    private val createAgentChatService: CreateAgentChatService,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = saveMemberWithNote(
        workspaceJpaRepository, userJpaRepository, memberJpaRepository, projectJpaRepository, noteJpaRepository)

    @Test
    fun `대상별 최신 활성 세션을 복원한다`() {
        val f = fixture()
        createAgentChatService(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))
        val latest = createAgentChatService(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))

        val active = service(f.userId, GetActiveAgentChatQuery(AgentChatScope.NOTE, null, f.noteId))

        assertThat(active?.chatId).isEqualTo(latest.chatId)
    }

    @Test
    fun `활성 세션이 없으면 null을 반환한다`() {
        val f = fixture()
        assertThat(service(f.userId, GetActiveAgentChatQuery(AgentChatScope.WORKSPACE, f.workspaceId, null))).isNull()
    }

    @Test
    fun `비멤버는 조회할 수 없다`() {
        val f = fixture()
        val outsider = fixture()
        assertThatThrownBy {
            service(outsider.userId, GetActiveAgentChatQuery(AgentChatScope.WORKSPACE, f.workspaceId, null))
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
```

- [ ] **Step 2: 실패 확인** → 컴파일 실패
- [ ] **Step 3: 구현**

```kotlin
package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatResult
import com.heymoa.agentchat.application.dto.GetActiveAgentChatQuery
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetActiveAgentChatService(
    private val agentChatRepository: AgentChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, query: GetActiveAgentChatQuery): AgentChatResult? {
        val chat = when (query.scope) {
            AgentChatScope.WORKSPACE -> {
                val workspaceId = requireNotNull(query.workspaceId) { "workspace 스코프는 workspaceId가 필요합니다." }
                workspaceAccessHandler.requireMember(workspaceId, userId)
                agentChatRepository.findActiveByUserIdAndWorkspaceId(userId, workspaceId)
            }
            AgentChatScope.NOTE -> {
                val noteId = requireNotNull(query.noteId) { "note 스코프는 noteId가 필요합니다." }
                noteAccessHandler.requireNoteMember(userId, noteId)
                agentChatRepository.findActiveByUserIdAndNoteId(userId, noteId)
            }
        }
        return chat?.let(AgentChatResult::from)
    }
}
```

- [ ] **Step 4: 통과 확인** → PASS
- [ ] **Step 5: 커밋** — `git commit -m "feat: 개인 챗봇 활성 세션 조회 (새로고침 복원)"`

---

### Task 4: 중계 재배선 — scope 멤버십 검증 + AI payload 확장

**Files:**
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/RelayAgentChatMessageService.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/ToolCredentialsHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/application/DispatchAgentChatHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/infra/ai/dto/AgentChatMessageApiRequest.kt`
- Test: `src/test/kotlin/com/heymoa/agentchat/application/RelayAgentChatMessageServiceIT.kt` (기존 갱신)

**Interfaces:**
- Consumes: Task 1 `chat.scope/workspaceId/noteId`, `AgentChatScope`
- Produces:
  ```kotlin
  // ToolCredentialsHandler — buildForNote 삭제, 단일 진입점
  fun buildForWorkspace(workspaceId: String): ToolCredentialsResult
  // DispatchAgentChatHandler
  fun stream(chatId: String, scope: AgentChatScope, workspaceId: String, noteId: String?,
             requestedBy: String, message: String, toolCredentials: Map<String, String>,
             onEvent: (String, String) -> Unit): String?
  data class AgentChatMessageApiRequest(
      val message: String, val scope: String, val workspaceId: String, val noteId: String?,
      val requestedBy: String, val toolCredentials: Map<String, String>) // scope 소문자 "workspace"|"note"
  ```

- [ ] **Step 1: IT 갱신 (실패 확인)** — `RelayAgentChatMessageServiceIT`:
  - `saveChat`을 scope 기반으로 교체:
    ```kotlin
    private fun saveNoteChat(f: MemberFixture): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.createNoteScope(f.userId, f.workspaceId, f.noteId, "대화")).id)

    private fun saveWorkspaceChat(f: MemberFixture): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.createWorkspaceScope(f.userId, f.workspaceId, "대화")).id)
    ```
  - 기존 `노트 없는 채팅은 ... 빈 credentials` 테스트 **삭제** (모든 채팅이 workspace를 가지므로 갭 해소) → 대체 테스트:
    ```kotlin
    @Test
    fun `워크스페이스 스코프 채팅도 워크스페이스 토큰을 동봉하고 scope 메타를 보낸다`() {
        val f = saveFixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(f.workspaceId, ToolProvider.LINEAR, f.userId,
                tokenEncryptor.encrypt("linear-access-token"), null, Instant.now().plusSeconds(3600), "read"))
        val chatId = saveWorkspaceChat(f)
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"))

        service.relay(f.userId, chatId, "질문") { _, _ -> }
        val body = server.takeRequest().body.readUtf8()

        assertThat(body).contains("linear-access-token")
            .contains("\"scope\":\"workspace\"").contains(f.workspaceId).contains("\"requestedBy\":\"테스트\"")
    }
    ```
  - 탈퇴자 테스트는 workspace 스코프 채팅에도 동작해야 한다 (relay가 workspace 멤버십 검증).

- [ ] **Step 2: 실패 확인** → 컴파일 실패
- [ ] **Step 3: 구현**

`ToolCredentialsHandler.kt` — noteAccessHandler·projectRepository 의존 제거, 전체:
```kotlin
package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.integration.application.GetToolAccessTokenHandler
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Component

/** 워크스페이스에 연동된 도구들의 단기 access token을 provider별로 모은다 (멤버십 검증은 relay가 선행). */
@Component
class ToolCredentialsHandler(private val getToolAccessTokenHandler: GetToolAccessTokenHandler) {
    fun buildForWorkspace(workspaceId: String): ToolCredentialsResult {
        val credentials = ToolProvider.entries.mapNotNull { provider ->
            getToolAccessTokenHandler.invoke(workspaceId, provider)?.let { credentialKey(provider) to it }
        }.toMap()
        return ToolCredentialsResult(credentials)
    }

    private fun credentialKey(provider: ToolProvider): String = provider.name.lowercase()
}
```

`RelayAgentChatMessageService.kt` — 멤버십 검증을 scope 분기로 (WorkspaceAccessHandler·UserRepository 주입 추가):
```kotlin
package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service

/**
 * agent 채팅 메시지 중계: 소유·멤버십 검증 → 크리덴셜 → 유저 메시지 tee → AI SSE passthrough →
 * 정상 종료 시 assistant tee. 검증·크리덴셜이 tee보다 먼저다(탈퇴자 메시지가 히스토리에 남지 않게).
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val noteAccessHandler: NoteAccessHandler,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val userRepository: UserRepository,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
) {
    /** 스트림을 열기 전 fail-fast: 소유권 + 현재 멤버십 (scope 분기). */
    fun requireOwnedChat(userId: String, chatId: String) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        requireCurrentMembership(userId, chat)
    }

    fun relay(userId: String, chatId: String, message: String, onEvent: (String, String) -> Unit) {
        val chat = agentChatAccessHandler.requireOwnedChat(userId, chatId)
        requireCurrentMembership(userId, chat)
        val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
        val requestedBy = userRepository.findById(userId)?.name ?: throw UserNotFoundException()
        appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.USER, message)

        var terminalEvent: Pair<String, String>? = null
        val finalContent = dispatchAgentChatHandler.stream(
            chatId, chat.scope, chat.workspaceId, chat.noteId, requestedBy, message, credentials.credentials,
        ) { name, data ->
            if (name == EVENT_MESSAGE_END) terminalEvent = name to data else onEvent(name, data)
        }
        if (finalContent != null) {
            appendAgentChatMessageHandler.append(chatId, AgentChatMessageRole.ASSISTANT, finalContent)
        }
        terminalEvent?.let { (name, data) -> onEvent(name, data) }
    }

    private fun requireCurrentMembership(userId: String, chat: AgentChat) {
        when (chat.scope) {
            AgentChatScope.NOTE -> noteAccessHandler.requireNoteMember(userId, requireNotNull(chat.noteId))
            AgentChatScope.WORKSPACE -> workspaceAccessHandler.requireMember(chat.workspaceId, userId)
        }
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
    }
}
```
(`UserNotFoundException` 경로는 `src/main/kotlin/com/heymoa/user/application/exception/` 확인 — 없으면 기존 사용처를 grep해 실제 예외 사용)

`DispatchAgentChatHandler.kt`:
```kotlin
fun stream(
    chatId: String,
    scope: AgentChatScope,
    workspaceId: String,
    noteId: String?,
    requestedBy: String,
    message: String,
    toolCredentials: Map<String, String>,
    onEvent: (String, String) -> Unit,
): String? {
    val request = AgentChatMessageApiRequest(
        message = message,
        scope = scope.name.lowercase(),
        workspaceId = workspaceId,
        noteId = noteId,
        requestedBy = requestedBy,
        toolCredentials = toolCredentials,
    )
    return agentChatSseClient.stream(chatId, request, onEvent)
}
```

- [ ] **Step 4: 통과 확인** — `./gradlew test --tests "com.heymoa.agentchat.*"` → PASS
- [ ] **Step 5: 커밋** — `git commit -m "feat: AI 중계에 scope·workspaceId·requestedBy 전달 + scope별 멤버십 검증"`

---

### Task 5: presentation + DocsTest + 계약 검증

**Files:**
- Modify: `src/main/kotlin/com/heymoa/agentchat/presentation/api/dto/CreateAgentChatRequest.kt`, `AgentChatResponse.kt`
- Modify: `src/main/kotlin/com/heymoa/agentchat/presentation/api/AgentChatController.kt`
- Test: `src/test/kotlin/com/heymoa/agentchat/presentation/api/AgentChatControllerDocsTest.kt` (기존 갱신)

**Interfaces:**
- Consumes: Task 2·3의 서비스·DTO
- Produces: 계약(v2-draft)과 일치하는 public API —
  `POST /v1/agent-chats` `{scope("workspace"|"note"), workspaceId?, noteId?, title?}` 400/404/201,
  `GET /v1/agent-chats/active?scope=&workspaceId=|noteId=` 200(nullable data)/400

- [ ] **Step 1: DTO·컨트롤러 구현**

`CreateAgentChatRequest.kt`:
```kotlin
package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Size

data class CreateAgentChatRequest(
    val scope: AgentChatScope,
    @field:Size(min = 13, max = 13) val workspaceId: String? = null,
    @field:Size(min = 13, max = 13) val noteId: String? = null,
    @field:Size(max = AgentChat.MAX_TITLE_LENGTH) val title: String? = null,
) {
    @get:AssertTrue(message = "scope와 대상 식별자가 일치해야 합니다.")
    val scopeTargetValid: Boolean
        get() = when (scope) {
            AgentChatScope.WORKSPACE -> workspaceId != null && noteId == null
            AgentChatScope.NOTE -> noteId != null && workspaceId == null
        }

    fun toCommand(): CreateAgentChatCommand = CreateAgentChatCommand(scope, workspaceId, noteId, title)
}
```
주의: 요청 scope는 계약상 소문자("workspace") — Jackson enum 매핑을 위해 컨트롤러단에서 `@JsonCreator` 또는
`@JsonProperty`를 쓰지 말고, `AgentChatScope`에 Jackson이 대소문자 무시하도록 `spring.jackson.mapper.accept-case-insensitive-enums` 설정 여부를 확인하고, 없으면 request DTO의 scope 타입을 String으로 받고 `AgentChatScope.valueOf(scope.uppercase())` 변환 + `@Pattern(regexp = "workspace|note")`로 검증한다 (응답 직렬화도 소문자여야 하므로 응답 DTO는 `val scope: String = result.scope.name.lowercase()`).

`AgentChatResponse.kt` — 계약: scope=note면 workspaceId null 노출:
```kotlin
data class AgentChatResponse(
    val chatId: String,
    val scope: String,
    val workspaceId: String?,
    val noteId: String?,
    val title: String,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: AgentChatResult): AgentChatResponse = AgentChatResponse(
            chatId = result.chatId,
            scope = result.scope.name.lowercase(),
            workspaceId = if (result.scope == AgentChatScope.WORKSPACE) result.workspaceId else null,
            noteId = result.noteId,
            title = result.title,
            createdAt = result.createdAt,
        )
    }
}
```

`AgentChatController`에 active 조회 추가:
```kotlin
@GetMapping("/v1/agent-chats/active")
fun active(
    @AuthenticationPrincipal principal: UserPrincipal,
    @RequestParam scope: String,
    @RequestParam(required = false) @Size(min = 13, max = 13) workspaceId: String?,
    @RequestParam(required = false) @Size(min = 13, max = 13) noteId: String?,
): ResponseEntity<AppResponse<AgentChatResponse?>> {
    val parsed = runCatching { AgentChatScope.valueOf(scope.uppercase()) }
        .getOrElse { throw IllegalArgumentException("지원하지 않는 scope입니다: $scope") }
    require((parsed == AgentChatScope.WORKSPACE && workspaceId != null && noteId == null) ||
        (parsed == AgentChatScope.NOTE && noteId != null && workspaceId == null)) { "scope와 대상 식별자가 일치해야 합니다." }
    val result = getActiveAgentChatService(principal.userId, GetActiveAgentChatQuery(parsed, workspaceId, noteId))
    return ResponseEntity.ok(AppResponse.success(result?.let(AgentChatResponse::from)))
}
```
(`AppResponse.success(null)`이 data null 직렬화를 지원하는지 확인 — 아니면 nullable 성공 응답 헬퍼 추가)

- [ ] **Step 2: DocsTest 갱신** — `src/test/kotlin/com/heymoa/support/docs/AGENTS.md` 읽고:
  - `createAgentChat_Success` (workspace·note 두 example — 같은 identifier면 병합되므로 note 케이스는 `createAgentChat_Success` 하나에 example 두 개가 안 된다: **성공 테스트는 note scope 1건으로 문서화**하고 workspace scope는 body 검증만 하는 별도 테스트로 실행(문서 식별자는 동일 operation에 상태별 1개 원칙 유지)
  - `createAgentChat_BadRequest`(쌍 불일치), `createAgentChat_NoteNotFoundException`
  - `getActiveAgentChat_Success`(활성 존재), null 케이스는 같은 200이므로 example 병합 확인, `getActiveAgentChat_BadRequest`
  - 필드 계약: scope enum ["workspace","note"], workspaceId/noteId nullable 구분, createdAt date-time
- [ ] **Step 3: 전체 검증** — `./gradlew spotlessApply && rm -rf build/generated-snippets build/api-spec && ./gradlew spotlessCheck build openapi3` → BUILD SUCCESSFUL
- [ ] **Step 4: 생성 스펙 diff** — `build/api-spec/openapi3.yml`의 `POST /v1/agent-chats`·`GET /v1/agent-chats/active`가 v2-draft와 operationId·상태코드·필드 일치 확인 (venv pyyaml 스크립트)
- [ ] **Step 5: 커밋** — `git commit -m "feat: 개인 챗봇 scope API + 활성 세션 조회 문서화"`

---

## Self-Review 결과

- spec 커버리지: 데이터 모델(T1), 생성·전환·경합(T2), 활성 조회(T3), 중계·payload(T4), API·문서화(T5) — 전부 매핑됨
- 마이그레이션 backfill 검증은 T1의 build(전체 IT가 V10 위에서 돎)로 커버, 별도 마이그레이션 IT는 프리릴리즈라 생략(YAGNI)
- scope 소문자 직렬화(계약) vs enum 대문자(DB) 변환 지점 명시(T4 dispatch, T5 request/response)
- 타입 일관성: `AgentChatScope`·`AgentChatResult`·repository 메서드명이 태스크 간 동일함을 확인
