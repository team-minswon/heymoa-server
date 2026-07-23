package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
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
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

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
    fun `공유 챗봇 승인도 현재 노트 멤버십을 통과하면 AI로 중계된다`() {
        val f = saveFixture()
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
    fun `AI가 404를 주면 row를 EXPIRED로 정리하고 404다`() {
        val f = saveFixture()
        val chatId = savePersonalChat(f)
        savePendingApproval(f.userId, chatId)
        server.enqueue(MockResponse().setResponseCode(404))

        assertThatThrownBy { service(f.userId, chatId, APPROVAL_ID, "APPROVED") }
            .isInstanceOf(ApprovalNotFoundException::class.java)

        server.takeRequest()
        assertThat(approval().status).isEqualTo(ToolApprovalStatus.EXPIRED)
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
