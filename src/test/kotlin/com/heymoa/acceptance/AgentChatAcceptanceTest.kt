package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.AgentChatSteps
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

/**
 * 질문 → (ai 가 스트림에 쓴다) → 브라우저가 붙는다 → 끝날 때 정산 — 을 잇는 흐름.
 * 조각은 각자 검사가 보고, 여기서 보는 것은 **API 사이의 이음매**다: `202` 의 turnId 로 스트림을 열 수
 * 있는가, `GET /messages` 의 cursor 가 그 스트림의 좌표인가, 정산이 히스토리에 나타나는가.
 */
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
            // 앞 둘은 다시 안 오고, 끊긴 뒤의 것부터 전부 온다.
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
            // 생각 행은 카드 정산이 이미 넣었다. 재개 정산이 또 넣으면 여기가 둘이 된다.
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

    /** 리더 둘과 워치독이 같은 종료 프레임을 동시에 본다 — 다른 인스턴스에서 굳히는 것과 같은 모양이다. */
    @Test
    fun `다른_인스턴스에서_굳혀도_한_번이다`() {
        val (사용자, 대화ID) = 채팅.사용자와_대화를_준비한다("질문자", "twice@example.com")
        채팅.ai가_받는다()
        val 턴ID = 채팅.질문한다(사용자, 대화ID, "안녕")
        채팅.프레임을_쓴다(턴ID, AgentChatFrames.thinking("생각"), AgentChatFrames.messageEnd("답"))
        val gate = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(3)
        try {
            val jobs = listOf(
                Callable {
                    gate.await()
                    채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { it.awaitEnd() }
                },
                Callable {
                    gate.await()
                    채팅.스트림을_연다(사용자, 대화ID, 턴ID).use { it.awaitEnd() }
                },
                Callable {
                    gate.await()
                    채팅.워치독을_한_번_돌린다() >= 0
                },
            ).map { pool.submit(it) }
            gate.countDown()
            assertThat(jobs.map { it.get(20, TimeUnit.SECONDS) }).containsOnly(true)
        } finally {
            pool.shutdownNow()
        }

        채팅.히스토리를_조회한다(사용자, 대화ID)
            .statusCode(200)
            .body("data.messages.role", equalTo(listOf("USER", "THINKING", "ASSISTANT")))
    }

    companion object {
        private const val 승인ID = "0K9GVJT2C4AP1"
    }
}
