package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.AgentChatSteps
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.AgentChatFrames
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentChatAcceptanceTest(private val 채팅: AgentChatSteps) : AbstractAcceptanceTest() {
    @Test
    fun `답이_흐르는_중에_새로고침하면_이어받는다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "resume@example.com")
        채팅.ai가_받는다()
        val 턴ID = 채팅.질문한다(사용자, 대화ID, "이번 주 배포가 뭐였지")
        val 앞 = 채팅.프레임을_쓴다(
            턴ID,
            AgentChatFrames.messageStart(),
            AgentChatFrames.token("이번"),
            AgentChatFrames.token(" 주"),
            AgentChatFrames.thinking("회의록을 봅니다."),
        )

        val 받은둘 = 채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { it.events(2) }
        assertThat(받은둘.map { it.id }).isEqualTo(앞.take(2))

        val 뒤 = 채팅.프레임을_쓴다(턴ID, AgentChatFrames.token(" 배포는"), AgentChatFrames.token(" 금요일"))

        채팅.스트림을_연다(사용자, 대화ID, 턴ID, after = 받은둘.last().id).use { 다시 ->
            assertThat(다시.events(4).map { it.id }).isEqualTo(앞.drop(2) + 뒤)
            채팅.프레임을_쓴다(턴ID, AgentChatFrames.messageEnd("이번 주 배포는 금요일"))
            assertThat(다시.nextEvent()?.event).isEqualTo("message_end")
            assertThat(다시.awaitEnd()).isTrue()
        }

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.activeTurn", nullValue())
            .body("data.lastTurn.status", equalTo("COMPLETED"))
            .body("data.messages.role", equalTo(listOf("USER", "THINKING", "ASSISTANT")))
            .body("data.messages[2].content", equalTo("이번 주 배포는 금요일"))
    }

    @Test
    fun `탭을_닫아도_답이_남는다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "closed-tab@example.com")
        채팅.ai가_받는다()
        val 턴ID = 채팅.질문한다(사용자, 대화ID, "회의 요약해줘")
        채팅.프레임을_쓴다(턴ID, AgentChatFrames.token("요약"), AgentChatFrames.messageEnd("요약입니다"))

        assertThat(채팅.워치독을_한_번_돌린다()).isEqualTo(1)

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.lastTurn.status", equalTo("COMPLETED"))
            .body("data.messages[1].role", equalTo("ASSISTANT"))
            .body("data.messages[1].content", equalTo("요약입니다"))
    }

    @Test
    fun `중지하면_그때까지의_답이_남는다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "cancel@example.com")
        채팅.ai가_받는다()
        val 턴ID = 채팅.질문한다(사용자, 대화ID, "길게 답해줘")
        채팅.프레임을_쓴다(턴ID, AgentChatFrames.token("안"), AgentChatFrames.token("녕"), AgentChatFrames.token("하"))

        채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { 스트림 ->
            assertThat(스트림.events(3).map { it.event }).containsOnly("token")
            채팅.중지한다(사용자, 대화ID, 턴ID).statusCode(204)
            assertThat(스트림.nextEvent()?.event).isEqualTo("turn_cancelled")
            assertThat(스트림.awaitEnd()).isTrue()
        }

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.lastTurn.status", equalTo("CANCELLED"))
            .body("data.messages[1].content", equalTo("안녕하"))
        assertThat(채팅.취소가_요청됐다(턴ID)).isTrue()
    }

    @Test
    fun `승인을_건너_같은_턴으로_이어진다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "approval@example.com")
        채팅.ai가_받는다()
        val 턴ID = 채팅.질문한다(사용자, 대화ID, "배포 게이트 이슈 만들어줘")
        val 카드ID = 채팅.프레임을_쓴다(
            턴ID,
            AgentChatFrames.thinking("이슈를 만듭니다."),
            AgentChatFrames.toolCallStart("tc-w", "linear.create_issue", args = mapOf("title" to "배포 게이트")),
            AgentChatFrames.toolApprovalRequest(승인ID, "tc-w", "linear.create_issue", "Linear 이슈 생성"),
        ).last()

        채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { 스트림 ->
            assertThat(스트림.events(2).map { it.event }).containsExactly("thinking_delta", "tool_call_start")
            assertThat(스트림.nextEvent()?.event).isEqualTo("tool_approval_request")
            assertThat(스트림.awaitEnd()).isTrue()
        }

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.activeTurn.status", equalTo("WAITING_APPROVAL"))
            .body("data.activeTurn.pendingApproval.approvalId", equalTo(승인ID))
            .body("data.cursor", equalTo(카드ID))

        채팅.ai가_받는다()
        채팅.승인한다(사용자, 대화ID, 승인ID).statusCode(202).body("data.turnId", equalTo(턴ID))

        채팅.스트림을_연다(사용자, 대화ID, 턴ID, after = 카드ID).use { 스트림 ->
            채팅.프레임을_쓴다(
                턴ID,
                AgentChatFrames.toolApprovalResolved(승인ID, "APPROVED"),
                AgentChatFrames.toolCallResult(
                    "tc-w",
                    "success",
                    url = "https://linear.app/i/APP-1",
                    summary = "APP-1 생성",
                ),
                AgentChatFrames.token("만들었"),
                AgentChatFrames.messageEnd("만들었습니다"),
            )
            assertThat(스트림.events(4).map { it.event })
                .containsExactly("tool_approval_resolved", "tool_call_result", "token", "message_end")
            assertThat(스트림.awaitEnd()).isTrue()
        }

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.lastTurn.status", equalTo("COMPLETED"))
            .body("data.messages.findAll { it.role == 'THINKING' }", hasSize<Any>(1))
            .body("data.messages.findAll { it.role == 'TOOL' }", hasSize<Any>(2))
            .body("data.messages[-1].content", equalTo("만들었습니다"))
    }

    @Test
    fun `ai_가_거절하면_턴이_실패로_굳고_프레임이_온다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "rejected@example.com")
        채팅.ai가_거절한다(500)

        val 턴ID = 채팅.질문한다(사용자, 대화ID, "안녕")

        채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { 스트림 ->
            val 첫 = 스트림.nextEvent()
            assertThat(첫?.event).isEqualTo("turn_failed")
            assertThat(첫?.data).contains("UPSTREAM_ERROR")
            assertThat(스트림.awaitEnd()).isTrue()
        }
        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.lastTurn.status", equalTo("FAILED"))
            .body("data.lastTurn.failureCode", equalTo("UPSTREAM_ERROR"))
    }

    @Test
    fun `다른_인스턴스에서_굳혀도_한_번이다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "twice@example.com")
        채팅.ai가_받는다()
        val 턴ID = 채팅.질문한다(사용자, 대화ID, "안녕")
        채팅.프레임을_쓴다(턴ID, AgentChatFrames.thinking("생각"), AgentChatFrames.messageEnd("답"))
        val 스트림을_끝까지_읽는다 = { 채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { it.awaitEnd() } }

        val 결과 = runConcurrently(
            스트림을_끝까지_읽는다,
            스트림을_끝까지_읽는다,
            { 채팅.워치독을_한_번_돌린다() >= 0 },
        )

        assertThat(결과.map { it.getOrThrow() }).containsOnly(true)

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.messages.role", equalTo(listOf("USER", "THINKING", "ASSISTANT")))
    }

    companion object {
        private const val 승인ID = "0K9GVJT2C4AP1"
    }
}
