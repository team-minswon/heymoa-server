package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.application.dto.GetActiveAgentChatQuery
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.saveMemberWithNote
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
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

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
