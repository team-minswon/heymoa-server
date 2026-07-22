package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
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
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    @Test
    fun `노트와 연결해 채팅 세션을 생성한다`() {
        val f = fixture()

        val result = service(f.userId, CreateAgentChatCommand(f.noteId, "회의 후속"))

        assertThat(result.noteId).isEqualTo(f.noteId)
        assertThat(result.title).isEqualTo("회의 후속")
        assertThat(agentChatJpaRepository.findByIdAndUserId(result.chatId, f.userId)).isNotNull
    }

    @Test
    fun `제목 없이 만들면 기본 제목으로 생성한다`() {
        val f = fixture()

        val result = service(f.userId, CreateAgentChatCommand(f.noteId, null))

        assertThat(result.noteId).isEqualTo(f.noteId)
        assertThat(result.title).isEqualTo("새 대화")
    }
}
