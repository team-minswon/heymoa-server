package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class GetAgentChatMessagesServiceIT(
    private val service: GetAgentChatMessagesService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val agentChatMessageJpaRepository: AgentChatMessageJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {
    private fun fixture() = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    @Test
    fun `채팅 메시지를 시간순으로 반환한다`() {
        val f = fixture()
        val chat = agentChatJpaRepository.saveAndFlush(AgentChat.createWorkspaceScope(f.userId, f.workspaceId, "대화"))
        val chatId = requireNotNull(chat.id)
        agentChatMessageJpaRepository.saveAndFlush(AgentChatMessage.create(chatId, AgentChatMessageRole.USER, "질문"))
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.create(chatId, AgentChatMessageRole.ASSISTANT, "답변"),
        )

        val messages = service(f.userId, chatId)

        assertThat(messages).hasSize(2)
        assertThat(messages[0].role).isEqualTo(AgentChatMessageRole.USER)
        assertThat(messages[1].content).isEqualTo("답변")
    }

    @Test
    fun `TOOL 메시지는 toolEvent와 함께 조회된다`() {
        val f = fixture()
        val chat = agentChatJpaRepository.saveAndFlush(AgentChat.createWorkspaceScope(f.userId, f.workspaceId, "대화"))
        val chatId = requireNotNull(chat.id)
        agentChatMessageJpaRepository.saveAndFlush(
            AgentChatMessage.createTool(
                chatId,
                "테스트님이 승인 → Linear 이슈 생성",
                "linear.create_issue",
                "APPROVED",
                null,
                null,
            ),
        )

        val message = service(f.userId, chatId).single()

        assertThat(message.role).isEqualTo(AgentChatMessageRole.TOOL)
        val toolEvent = requireNotNull(message.toolEvent)
        assertThat(toolEvent.tool).isEqualTo("linear.create_issue")
        assertThat(toolEvent.decision).isEqualTo("APPROVED")
        assertThat(toolEvent.status).isNull()
        assertThat(toolEvent.url).isNull()
    }

    @Test
    fun `다른 유저의 채팅은 접근이 거부된다`() {
        val owner = fixture()
        val chat = agentChatJpaRepository.saveAndFlush(
            AgentChat.createWorkspaceScope(owner.userId, owner.workspaceId, "대화"),
        )
        val other = fixture()

        assertThatThrownBy { service(other.userId, requireNotNull(chat.id)) }
            .isInstanceOf(AgentChatNotFoundException::class.java)
    }
}
