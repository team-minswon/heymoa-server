package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatListCursor
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class GetAgentChatsServiceIT(
    private val service: GetAgentChatsService,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `옛 대화에 이어 쓰면 첫 줄로 올라온다`() {
        val f = fixtures.memberWithNote()
        val old = newChat(f)
        newChat(f)

        startHandler.start(f.userId, old, "이어 쓴 질문", emptyList())

        assertThat(service(f.userId, f.workspaceId).chats.first().chatId).isEqualTo(old)
    }

    @Test
    fun `updatedAt 내림차순이다`() {
        val f = fixtures.memberWithNote()
        val first = newChat(f)
        val second = newChat(f)
        val third = newChat(f)

        assertThat(service(f.userId, f.workspaceId).chats.map { it.chatId })
            .containsExactly(third, second, first)
    }

    @Test
    fun `같은 워크스페이스의 남의 대화가 안 나온다`() {
        val f = fixtures.memberWithNote()
        val mine = newChat(f)
        val neighbour = fixtures.addMember(f.workspace)
        fixtures.agentChat(requireNotNull(neighbour.id), f.workspaceId, "남의 것")

        assertThat(service(f.userId, f.workspaceId).chats.map { it.chatId }).containsExactly(mine)
    }

    @Test
    fun `워크스페이스 멤버가 아니면 404 다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        assertThatThrownBy { service(outsider.userId, f.workspaceId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `도는 턴이 있으면 배지가 붙는다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()

        val running = requireNotNull(service(f.userId, f.workspaceId).chats.single().runningTurn)

        assertThat(running.turnId).isEqualTo(turnId)
        assertThat(running.status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    @Test
    fun `승인 대기도 도는 턴으로 배지가 붙는다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val running = requireNotNull(service(f.userId, f.workspaceId).chats.single().runningTurn)

        assertThat(running.status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    @Test
    fun `확정된 턴에는 배지가 안 붙는다`() {
        val (f, chatId, turnId) = fixtures.liveTurn()
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        assertThat(service(f.userId, f.workspaceId).chats.single().runningTurn).isNull()
    }

    @Test
    fun `대화 둘이 동시에 도는 턴을 갖는다`() {
        val f = fixtures.memberWithNote()
        val a = newChat(f)
        val b = newChat(f)
        startHandler.start(f.userId, a, "질문 A", emptyList())
        startHandler.start(f.userId, b, "질문 B", emptyList())

        assertThat(service(f.userId, f.workspaceId).chats.mapNotNull { it.runningTurn }).hasSize(2)
    }

    @Test
    fun `쪽 크기를 안 보내면 50개이고 뒤에 더 있음을 알린다`() {
        val f = fixtures.memberWithNote()
        repeat(GetAgentChatsService.DEFAULT_LIMIT + 3) { newChat(f) }

        val page = service(f.userId, f.workspaceId)

        assertThat(page.chats).hasSize(GetAgentChatsService.DEFAULT_LIMIT)
        assertThat(page.hasMore).isTrue()
        assertThat(page.nextCursor?.chatId).isEqualTo(page.chats.last().chatId)
    }

    @Test
    fun `커서를 이어 읽으면 전건이 최근순으로 중복 없이 나온다`() {
        val f = fixtures.memberWithNote()
        val all = List(7) { newChat(f) }.reversed()

        val seen = mutableListOf<String>()
        var after: AgentChatListCursor? = null
        do {
            val page = service(f.userId, f.workspaceId, 3, after?.updatedAt, after?.chatId)
            seen += page.chats.map { it.chatId }
            after = page.nextCursor
            assertThat(page.hasMore).isEqualTo(after != null)
        } while (after != null)

        assertThat(seen).containsExactlyElementsOf(all)
    }

    @Test
    fun `딱 맞게 끝나는 쪽은 뒤에 더 있다고 하지 않는다`() {
        val f = fixtures.memberWithNote()
        repeat(3) { newChat(f) }

        val page = service(f.userId, f.workspaceId, 3)

        assertThat(page.chats).hasSize(3)
        assertThat(page.hasMore).isFalse()
        assertThat(page.nextCursor).isNull()
    }

    @Test
    fun `커서가 하나만 오면 처음부터 읽는다`() {
        val f = fixtures.memberWithNote()
        val first = newChat(f)
        val second = newChat(f)

        val page = service(f.userId, f.workspaceId, null, Instant.now(), null)

        assertThat(page.chats.map { it.chatId }).containsExactly(second, first)
    }

    @Test
    fun `제목이 비어도 기본 제목으로 나온다`() {
        val f = fixtures.memberWithNote()
        fixtures.agentChat(f.userId, f.workspaceId, "   ")

        assertThat(service(f.userId, f.workspaceId).chats.single().title).isEqualTo(AgentChat.DEFAULT_TITLE)
    }

    @Test
    fun `목록 한 줄이 본문도 승인 카드도 안 든다`() {
        val fields = com.heymoa.agentchat.application.dto.AgentChatSummary::class.java.declaredFields.map { it.name }

        assertThat(fields).containsExactlyInAnyOrder("chatId", "title", "titleSource", "updatedAt", "runningTurn")
    }

    private fun newChat(f: MemberWithNote): String = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
}
