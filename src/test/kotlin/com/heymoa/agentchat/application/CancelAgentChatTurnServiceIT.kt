package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatFrames
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TurnStreams
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

/**
 * 「중지」는 정산(취소)과 취소 키 하나다. 프레임을 세우는 일은 정산이 하고, 여기는 순서와 멱등만 본다.
 */
class CancelAgentChatTurnServiceIT(
    private val service: CancelAgentChatTurnService,
    private val startHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val streams: TurnStreams,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun newChat(f: MemberWithNote): String =
        requireNotNull(agentChatJpaRepository.saveAndFlush(AgentChat.create(f.userId, f.workspaceId, null)).id)

    @Test
    fun `취소가 턴을 굳히고 취소 키를 세우고 turn_cancelled 를 쓴다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        streams.xadd(turnId, AgentChatFrames.token("안"))

        service(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
        assertThat(streams.cancelRequested(turnId)).isTrue()
        assertThat(streams.names(turnId)).containsExactly("token", "turn_cancelled")
    }

    /** 답이 막 끝난 순간에 누른 것은 경합이지 오류가 아니다. 취소 키도 안 세운다 — ai 는 이미 끝났다. */
    @Test
    fun `이미 끝난 턴에 눌러도 성공이고 아무것도 안 쓴다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, Instant.now())

        service(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status).isEqualTo(AgentChatTurnStatus.COMPLETED)
        assertThat(streams.cancelRequested(turnId)).isFalse()
        assertThat(streams.exists(turnId)).isFalse()
    }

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

    /** 승인 대기가 대화를 잠그는 유일한 탈출구다. */
    @Test
    fun `승인 대기 중인 턴도 취소된다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val turnId = startHandler.start(f.userId, chatId, "질문", emptyList()).turnId
        turnRepository.settle(turnId, AgentChatTurnStatus.WAITING_APPROVAL, null, Instant.now())

        service(f.userId, chatId, turnId)

        assertThat(requireNotNull(turnRepository.findById(turnId)).status).isEqualTo(AgentChatTurnStatus.CANCELLED)
    }

    @Test
    fun `그 대화에 그 턴이 없으면 대화 없음으로 안 접는다`() {
        val f = fixtures.memberWithNote()
        val chatId = newChat(f)
        val other = fixtures.memberWithNote()
        val otherTurnId = startHandler.start(other.userId, newChat(other), "질문", emptyList()).turnId

        assertThrows<AgentChatTurnNotFoundException> { service(f.userId, chatId, otherTurnId) }
    }

    @Test
    fun `남의 대화는 존재를 은닉한다`() {
        val mine = fixtures.memberWithNote()
        val theirs = fixtures.memberWithNote()
        val theirChatId = newChat(theirs)
        val theirTurnId = startHandler.start(theirs.userId, theirChatId, "질문", emptyList()).turnId

        assertThrows<AgentChatNotFoundException> { service(mine.userId, theirChatId, theirTurnId) }
    }
}
