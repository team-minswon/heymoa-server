package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.sql.Timestamp
import java.time.Instant

class ResolveToolApprovalServiceIT(
    private val service: ResolveToolApprovalService,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `승인을 AI로 중계하고 row는 PENDING으로 남긴다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))

        service(f.userId, chatId, APPROVAL_ID, "APPROVED")

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/internal/v1/agent-chats/$chatId/approvals/$APPROVAL_ID")
        assertThat(request.body.readUtf8()).isEqualTo("""{"decision":"APPROVED"}""")
        // 확정의 단일 출처는 스트림 이벤트(tool_approval_resolved) tee다 — 승인 API는 row를 건드리지 않는다.
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `공유 챗봇 승인도 현재 노트 멤버십·회의 ACTIVE를 통과하면 AI로 중계된다`() {
        val f = saveFixture()
        startMeeting(f)
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))

        service(f.userId, chatId, APPROVAL_ID, "APPROVED")

        assertThat(server.takeRequest().path).isEqualTo("/internal/v1/agent-chats/$chatId/approvals/$APPROVAL_ID")
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `입력자가 아니면 403이고 AI를 호출하지 않는다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        val before = server.requestCount

        assertThatThrownBy { service("0000000000000", chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(NotApprovalOwnerException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `워크스페이스에서 제외된 유저의 개인 챗 승인은 거부되고 AI를 호출하지 않는다`() {
        // 승인은 스트림 밖 별도 요청이라 요청 생성 시점 권한만 믿으면 탈퇴자가 쓰기 도구를 승인할 수 있다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        removeFromWorkspace(f.userId)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(WorkspaceNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `워크스페이스에서 제외된 유저의 공유 챗 승인은 거부되고 AI를 호출하지 않는다`() {
        val f = saveFixture()
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        removeFromWorkspace(f.userId)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(WorkspaceNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)
    }

    @Test
    fun `없는 approvalId면 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, "no-such-approval", "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `chatId가 일치하지 않으면 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, OTHER_CHAT_ID, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `PENDING이 아니면 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val resolved = ToolApproval.create(APPROVAL_ID, chatId, f.userId, "linear.create_issue", null)
        resolved.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(resolved)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "REJECTED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `비입력자여도 비PENDING이면 403이 아니라 404다`() {
        // 검증 순서 회귀 방지 — 403을 먼저 주면 approval의 존재·처리 상태가 비입력자에게 새어 나간다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val otherUserId = saveFixture().userId
        val resolved = ToolApproval.create(APPROVAL_ID, chatId, f.userId, "linear.create_issue", null)
        resolved.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(resolved)

        assertThatThrownBy { service(otherUserId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)
    }

    @Test
    fun `AI 404와 스트림 확정이 겹쳐도 확정을 덮어쓰지 않는다`() {
        // detached merge였다면 APPROVED가 EXPIRED로 되돌아간다(lost update) — 조건부 UPDATE 검증.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        val approval = savePendingApproval(f.userId, chatId)
        approval.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(approval)

        val expired = toolApprovalRepository.expireIfPending(APPROVAL_ID)

        assertThat(expired).isFalse()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.APPROVED)
    }

    @Test
    fun `중복 승인의 두 번째가 AI 404를 받아도 row는 PENDING으로 남아 뒤이은 확정을 죽이지 않는다`() {
        // 더블 클릭: 첫 요청이 interrupt를 소비하고 두 번째가 404를 받는다. 두 번째가 row를 EXPIRED로
        // 만들면 뒤늦게 도착한 tool_approval_resolved가 비-PENDING이라 무시돼 승인 이력과 TOOL 메시지가
        // 사라진다 — AI 404는 만료와 구분되지 않으므로 row를 건드리지 않는다(만료는 시간·스케줄러 몫).
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(404))

        service(f.userId, chatId, APPROVAL_ID, "APPROVED")
        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        server.takeRequest()
        server.takeRequest()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.PENDING)

        // 뒤이어 도착한 스트림 확정이 정상적으로 APPROVED + TOOL tee를 만든다.
        val teed = mutableListOf<List<String?>>()
        toolApprovalEventHandler.handle(
            chatId,
            f.userId,
            "테스트",
            "tool_approval_resolved",
            """{"approvalId":"$APPROVAL_ID","decision":"APPROVED"}""",
            emptyMap(),
        ) { content, toolName, decision, status, url -> teed += listOf(content, toolName, decision, status, url) }

        assertThat(approval().status).isEqualTo(ToolApprovalStatus.APPROVED)
        assertThat(teed).containsExactly(
            listOf("테스트님이 승인 → Linear 이슈 생성", "linear.create_issue", "APPROVED", null, null),
        )
    }

    @Test
    fun `대기 상한을 넘긴 PENDING은 404이고 AI를 호출하지 않는다`() {
        // 프로세스가 죽어 relay의 정리가 못 돌면 row가 영구 PENDING이다 — status만 보면 영원히
        // 승인 가능해 보이지만 재개할 스트림이 없다.
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        backdate(APPROVAL_ID)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    /** 대기 상한(300초)을 넘긴 것으로 만든다 — createdAt은 @CreatedDate라 JPA로는 못 바꾼다. */
    private fun backdate(approvalId: String) {
        jdbcTemplate.update(
            "update agent_chat_approvals set created_at = ? where id = ?",
            Timestamp.from(Instant.now().minus(ToolApproval.WAIT_TIMEOUT).minusSeconds(1)),
            approvalId,
        )
    }

    private fun saveFixture(): MemberFixture = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    private fun savePersonalChat(f: MemberFixture): String = requireNotNull(
        agentChatJpaRepository.saveAndFlush(AgentChat.createWorkspaceScope(f.userId, f.workspaceId, "대화")).id,
    )

    @Test
    fun `회의가 끝난 공유 챗봇 승인은 거부되고 AI를 호출하지 않는다`() {
        // 승인은 스트림 밖 요청이라 그 사이 회의가 끝날 수 있다. 여기서 막지 않으면 도구는 실행되고
        // tee만 실패해 외부 변경이 히스토리에 남지 않는다 — 입력 경로(relay)와 게이트를 맞춘다.
        val f = saveFixture()
        startMeeting(f)
        val chatId = saveSharedChat(f)
        savePendingApproval(f.userId, chatId)
        endMeeting(f)
        val before = server.requestCount

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(MeetingNotActiveException::class.java)

        assertThat(server.requestCount).isEqualTo(before)
    }

    private fun startMeeting(f: MemberFixture) = mutateNote(f) { it.startMeetingBy(f.userId) }

    private fun endMeeting(f: MemberFixture) = mutateNote(f) { it.endMeetingBy(f.userId) }

    private fun mutateNote(f: MemberFixture, block: (Note) -> Unit) {
        val note = requireNotNull(noteJpaRepository.findByIdOrNull(f.noteId))
        block(note)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun saveSharedChat(f: MemberFixture): String = requireNotNull(
        noteSharedChatJpaRepository.saveAndFlush(NoteSharedChat.create(f.noteId, f.workspaceId)).id,
    )

    private fun removeFromWorkspace(userId: String) {
        memberJpaRepository.deleteAll(memberJpaRepository.findAll().filter { it.userId == userId })
        memberJpaRepository.flush()
    }

    private fun savePendingApproval(userId: String, chatId: String): ToolApproval = toolApprovalJpaRepository
        .saveAndFlush(ToolApproval.create(APPROVAL_ID, chatId, userId, "linear.create_issue", "Linear 이슈 생성"))

    private fun approval(): ToolApproval = requireNotNull(toolApprovalJpaRepository.findByIdOrNull(APPROVAL_ID))

    companion object {
        private const val APPROVAL_ID = "ap-1"

        /** 어떤 챗에도 속하지 않는 13자리 id — chatId 불일치(404) 검증용. */
        private const val OTHER_CHAT_ID = "0K9GVJT2C4Q2B"

        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun aiEndpoint(registry: DynamicPropertyRegistry) {
            registry.add("analysis.ai.base-url") { server.url("/").toString() }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
