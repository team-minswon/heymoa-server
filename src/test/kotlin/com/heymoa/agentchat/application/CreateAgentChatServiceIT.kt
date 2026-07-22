package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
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
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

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
    fun `새 대화 시작은 같은 대상의 기존 활성 세션만 비활성 전환한다`() {
        val f = fixture()
        val workspaceChat =
            service(f.userId, CreateAgentChatCommand(AgentChatScope.WORKSPACE, f.workspaceId, null, null))
        val noteChat = service(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))
        val secondNoteChat = service(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))

        val rows = agentChatJpaRepository.findAll().associateBy { it.id }
        assertThat(rows.getValue(workspaceChat.chatId).active).isTrue() // 다른 대상 무영향
        assertThat(rows.getValue(noteChat.chatId).active).isFalse() // 같은 대상만 전환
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

    @Test
    fun `같은 대상에 동시 생성 요청이 셋 겹쳐도 전부 성공하고 활성 세션은 하나만 남는다`() {
        val f = fixture()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(3)
        try {
            val futures = (1..3).map {
                executor.submit(
                    Callable {
                        start.await()
                        runCatching {
                            service(f.userId, CreateAgentChatCommand(AgentChatScope.NOTE, null, f.noteId, null))
                        }
                    },
                )
            }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results).allMatch { it.isSuccess } // 재시도끼리 재충돌해도 반복 재시도로 전부 성공

            val activeChats = agentChatJpaRepository.findAll()
                .filter { it.userId == f.userId && it.noteId == f.noteId && it.active }
            assertThat(activeChats).hasSize(1)
        } finally {
            executor.shutdownNow()
        }
    }
}
