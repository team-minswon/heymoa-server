package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.Instant

/**
 * **취소는 명시적 명령이다.** 연결을 끊는 것이 취소를 뜻하면 「끊긴 것」과 「그만둔 것」을
 * 구별할 방법이 없다.
 */
class CancelAgentChatTurnServiceIT(
    private val service: CancelAgentChatTurnService,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val eventBuffer: AgentChatEventBuffer,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    private fun newChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)

    /** **구독을 행동 전에 붙인다.** 끝난 뒤에 붙으면 종료 프레임 뒤부터 재생하므로 안 온다. */
    private fun watch(chatId: String): AgentChatEventBuffer.Subscription = eventBuffer.subscribe(chatId)

    private fun AgentChatEventBuffer.Subscription.names(): List<String> =
        use { generateSequence { it.poll(Duration.ZERO) }.map { event -> event.name }.toList() }

    private fun forceStatus(turnId: String, status: AgentChatTurnStatus) {
        jdbcTemplate.update("update agent_chat_turns set status = ? where id = ?", status.name, turnId)
    }

    @Test
    fun `취소가 턴을 세우고 turn_cancelled 를 쏜다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        val watcher = watch(chatId)

        service(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(watcher.names()).contains("turn_cancelled")
    }

    /**
     * 답이 막 끝난 순간에 누른 것은 **경합이지 오류가 아니다.** 오류로 내면 화면이
     * 「중지가 실패했다」를 그려야 한다.
     */
    @Test
    fun `이미 끝난 턴에 눌러도 성공이고 이벤트를 다시 안 쏜다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())
        val watcher = watch(chatId)

        service(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(watcher.names()).doesNotContain("turn_cancelled")
    }

    /** 실패로 굳은 턴을 취소로 덮어쓰면 「왜 멈췄나」가 사라진다. */
    @Test
    fun `실패로 굳은 턴을 취소가 덮어쓰지 않는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, TurnFailureCode.UPSTREAM_ERROR, Instant.now())

        service(f.userId, chatId, turnId)

        val row = requireNotNull(turnRepository.findById(turnId))
        assertThat(row.status).isEqualTo(AgentChatTurnStatus.FAILED)
        assertThat(row.failureCode).isEqualTo(TurnFailureCode.UPSTREAM_ERROR)
    }

    /**
     * 승인 대기가 대화를 잠그는 **유일한 탈출구**다. `IN_PROGRESS`만 받으면 막다른 골목이 된다.
     */
    @Test
    fun `승인 대기 중인 턴도 취소된다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        forceStatus(turnId, AgentChatTurnStatus.WAITING_APPROVAL)

        service(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status)
            .isEqualTo(AgentChatTurnStatus.CANCELLED)
    }

    /** 접으면 화면이 「대화가 사라졌다」로 읽고 통째로 다시 연다 — 대화는 멀쩡하다. */
    @Test
    fun `그 대화에 그 턴이 없으면 대화 없음으로 안 접는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val other = fixtures.memberWithNote()
        val otherChatId = newChat(other)
        val otherTurnId = startHandler.start(other.userId, otherChatId, "질문", emptyList()).turnId

        assertThrows<AgentChatTurnNotFoundException> { service(f.userId, chatId, otherTurnId) }
    }

    /** 소유권 판정이 턴 판정보다 **먼저** 지나야 남의 대화의 턴 존재가 안 샌다. */
    @Test
    fun `남의 대화는 존재를 은닉한다`() {
        val mine = fixtures.memberWithNote()
        val theirs = fixtures.memberWithNote()
        val theirChatId = newChat(theirs)
        val theirTurnId = startHandler.start(theirs.userId, theirChatId, "질문", emptyList()).turnId

        assertThrows<AgentChatNotFoundException> { service(mine.userId, theirChatId, theirTurnId) }
    }
}
