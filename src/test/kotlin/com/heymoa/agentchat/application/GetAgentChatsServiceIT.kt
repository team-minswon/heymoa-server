package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 목록이 답하는 것은 둘이다 — **어느 대화가 있나**와 **어느 대화가 도나**.
 *
 * ⚠️ **여기서 `WAITING_APPROVAL` 은 「도는 턴」에 든다.** 이 자리의 질문이 「배지를 붙일까」라서다 —
 * 「구독을 열어 둘까」는 다른 질문이고 답이 반대다(APP-486).
 */
class GetAgentChatsServiceIT(
    private val service: GetAgentChatsService,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val seqAllocator: AgentChatSeqAllocator,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /**
     * ★ **정렬이 참이 되는 자리는 턴 시작이다.** 메시지도 턴도 다른 표라, 대화 행을 건드리는
     * 것이 없으면 정렬이 조용히 **생성 역순**이 되고 「옛 대화에 이어 쓰면 위로 올라온다」가
     * **화면상 멀쩡한 채로** 거짓이 된다.
     */
    @Test
    fun `옛 대화에 이어 쓰면 첫 줄로 올라온다`() {
        val f = fixtures.memberWithNote()
        val old = newChat(f)
        newChat(f)

        startHandler.start(f.userId, old, "이어 쓴 질문", emptyList())

        assertThat(service(f.userId, f.workspaceId).first().chatId).isEqualTo(old)
    }

    /**
     * ⚠️ **번호 블록을 떼는 UPDATE 로는 부족하다.** 블록이 1,000이라 **첫 턴에서 뗀 블록을 그
     * 뒤 턴들이 재사용**하고 그동안 `allocateSeqBlock` 이 아예 안 돈다 — A 를 쓰고 B 를 쓰고
     * 다시 A 에 질문하면 A 가 B 아래에 남는다. APP-485 가 「블록을 뗄 때가 곧 활동이 있을
     * 때」라고 적었지만 그것이 **턴 시작이 아니었다.**
     */
    @Test
    fun `블록이 남아 있어도 두 번째 턴이 대화를 위로 올린다`() {
        val f = fixtures.memberWithNote()
        val a = newChat(f)
        val b = newChat(f)
        // A 가 첫 턴에서 블록을 뗀다. 그 뒤 턴들은 재사용하므로 UPDATE 가 안 돈다.
        val firstTurn = startHandler.start(f.userId, a, "첫 질문", emptyList()).turnId
        seqAllocator.next(a)
        turnRepository.settle(firstTurn, AgentChatTurnStatus.COMPLETED, null, Instant.now())
        startHandler.start(f.userId, b, "B 질문", emptyList())

        startHandler.start(f.userId, a, "두 번째 질문", emptyList())

        assertThat(service(f.userId, f.workspaceId).first().chatId).isEqualTo(a)
    }

    @Test
    fun `updatedAt 내림차순이다`() {
        val f = fixtures.memberWithNote()
        val first = newChat(f)
        val second = newChat(f)
        val third = newChat(f)

        assertThat(service(f.userId, f.workspaceId).map { it.chatId })
            .containsExactly(third, second, first)
    }

    /** **대화는 개인 것이다.** 워크스페이스만으로 좁히면 남의 대화 제목이 통째로 나간다. */
    @Test
    fun `같은 워크스페이스의 남의 대화가 안 나온다`() {
        val f = fixtures.memberWithNote()
        val mine = newChat(f)
        val neighbour = fixtures.addMember(f.workspace)
        agentChatJpaRepository.saveAndFlush(AgentChat.create(requireNotNull(neighbour.id), f.workspaceId, "남의 것"))

        assertThat(service(f.userId, f.workspaceId).map { it.chatId }).containsExactly(mine)
    }

    /** 없는 워크스페이스와 남의 워크스페이스를 **같은 오류로 접는다** — 갈라 답하면 존재가 샌다. */
    @Test
    fun `워크스페이스 멤버가 아니면 404 다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        assertThatThrownBy { service(outsider.userId, f.workspaceId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `도는 턴이 있으면 배지가 붙는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId

        val running = requireNotNull(service(f.userId, f.workspaceId).single().runningTurn)

        assertThat(running.turnId).isEqualTo(turnId)
        assertThat(running.status).isEqualTo(AgentChatTurnStatus.IN_PROGRESS)
    }

    /** ★ 같은 낱말이지만 **재는 것이 다르다** — 저기는 「구독을 열까」, 여기는 「배지를 붙일까」. */
    @Test
    fun `승인 대기도 도는 턴으로 배지가 붙는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        val running = requireNotNull(service(f.userId, f.workspaceId).single().runningTurn)

        assertThat(running.status).isEqualTo(AgentChatTurnStatus.WAITING_APPROVAL)
    }

    @Test
    fun `확정된 턴에는 배지가 안 붙는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        assertThat(service(f.userId, f.workspaceId).single().runningTurn).isNull()
    }

    /** 대화 둘이 각자 도는 것이 정상이다 — 대화당 도는 턴 하나는 그대로다. */
    @Test
    fun `대화 둘이 동시에 도는 턴을 갖는다`() {
        val f = fixtures.memberWithNote()
        val a = newChat(f)
        val b = newChat(f)
        startHandler.start(f.userId, a, "질문 A", emptyList())
        startHandler.start(f.userId, b, "질문 B", emptyList())

        assertThat(service(f.userId, f.workspaceId).mapNotNull { it.runningTurn }).hasSize(2)
    }

    /** **넘기면 옛 대화에 못 닿는다.** 알고도 미룬 것이고 cursor 와 삭제가 함께 온다. */
    @Test
    fun `상한 50 을 넘기지 않는다`() {
        val f = fixtures.memberWithNote()
        repeat(GetAgentChatsService.MAX_CHATS + 3) { newChat(f) }

        assertThat(service(f.userId, f.workspaceId)).hasSize(GetAgentChatsService.MAX_CHATS)
    }

    /** `title` 은 절대 `null` 이 아니다 — 빈 값이면 기본 제목이다. */
    @Test
    fun `제목이 비어도 기본 제목으로 나온다`() {
        val f = fixtures.memberWithNote()
        agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, "   "))

        assertThat(service(f.userId, f.workspaceId).single().title).isEqualTo(AgentChat.DEFAULT_TITLE)
    }

    /** 목록은 폴링으로 돈다 — 50개분 본문이 주기마다 흐를 이유가 없다. */
    @Test
    fun `목록 한 줄이 본문도 승인 카드도 안 든다`() {
        val fields = com.heymoa.agentchat.application.dto.AgentChatSummary::class.java.declaredFields.map { it.name }

        assertThat(fields).containsExactlyInAnyOrder("chatId", "title", "updatedAt", "runningTurn")
    }

    private fun newChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)
}
