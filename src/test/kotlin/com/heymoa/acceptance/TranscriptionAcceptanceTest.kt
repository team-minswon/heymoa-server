package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.BillingSteps
import com.heymoa.support.acceptance.NoteSteps
import com.heymoa.support.acceptance.TranscriptionSteps
import com.heymoa.support.soniox.MockSoniox
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.greaterThan
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test

/**
 * 노트를 만들고 → 전사 세션을 열고 → STOMP로 음성을 넣어 확정하고 → 끝내고 → 노트 전사문으로
 * 읽기까지.
 *
 * REST 넷(노트 생성 · 세션 생성 · 세션 조회 · 전사문 조회)과 STOMP 한 벌을 잇는다. 각각은
 * `NoteControllerDocsTest`·`TranscriptionSessionControllerApiTest`·
 * `TranscriptionStompControllerApiTest`가 따로 본다. 여기서 보는 것은 **STOMP로 흘린 음성이
 * REST 전사문 조회에 같은 것으로 나타나는가** — 프로토콜을 건너뛰는 그 연결은 이렇게만 확인된다.
 */
class TranscriptionAcceptanceTest(
    private val 노트: NoteSteps,
    private val 전사: TranscriptionSteps,
    private val 결제: BillingSteps,
) : AbstractAcceptanceTest() {
    @Test
    fun `전사한 음성은 노트 전사문으로 남고 세션은 완료된다`() {
        val (사용자, 노트ID) = 노트.회의_노트를_준비한다("기록자", "recorder@example.com")
        MockSoniox.server.enqueueTranscript(listOf("오늘 ", "오늘 회의"), "오늘 회의")
        val 세션ID = 전사.전사를_시작한다(사용자, 노트ID)

        전사.접속한다(사용자, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))

            // 업체가 비확정으로만 보낸 구간이다 — 확정 토막은 비어 있고 키는 그대로 나간다.
            연결.받는다("partial").let {
                assertThat(it["confirmedText"].asString()).isEmpty()
                assertThat(it["pendingText"].asString()).isEqualTo("오늘 ")
            }
            연결.받는다("partial").let {
                assertThat(it["confirmedText"].asString()).isEmpty()
                assertThat(it["pendingText"].asString()).isEqualTo("오늘 회의")
            }

            // 브라우저가 확정 시점을 정하지 않는다 (APP-416). 남은 오디오는 stop 이 확정한다
            연결.끝낸다()
            assertThat(연결.받는다("final")["startedAtMs"].asLong()).isZero()
            assertThat(연결.받는다("completed")["sessionId"].asString()).isEqualTo(세션ID)
        }

        전사.세션이_상태가_되기를_기다린다(사용자, 세션ID, "COMPLETED")
        전사.세션을_조회한다(사용자, 세션ID)
            .statusCode(200)
            .body("data.endReason", nullValue())

        전사.전사문을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.segments.size()", equalTo(1))
            .body("data.segments[0].text", equalTo("오늘 회의"))

        // 음성이 앱 안에서 멈추지 않고 실제로 STT 제공자까지 나갔는가.
        assertThat(MockSoniox.server.receivedAudioFrameCount()).isPositive()
    }

    @Test
    fun `완료한 노트를 다시 전사하면 새 세션이 붙고 전사문이 이어진다`() {
        val (사용자, 노트ID) = 노트.회의_노트를_준비한다("재개자", "resumer@example.com")

        val 첫_세션ID = 전사.한_구간을_전사한다(사용자, 노트ID, "첫 번째 구간")
        val 두번째_세션ID = 전사.한_구간을_전사한다(사용자, 노트ID, "두 번째 구간")

        assertThat(두번째_세션ID).isNotEqualTo(첫_세션ID)
        전사.전사문을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.segments.size()", equalTo(2))
            .body("data.segments[0].text", equalTo("첫 번째 구간"))
            .body("data.segments[1].text", equalTo("두 번째 구간"))
    }

    /**
     * 녹음 사용량(APP-1562)이 실제 전사 경로(REST 시작 → STOMP 음성 → stop 봉인 → 완료)로 열리고 정산되는가. `reservedSamples` 는 예약
     * 수량이 아니라 열린 녹음 수라 녹음 중에는 0 보다 크고 끝나면 0 이다. 포트를 직접 부르는
     * `RecordingUsageHandlerIT` 가 못 보는 연결이다(codex 리뷰 2회차 12번). 시험 프로필은 S3 적재가 꺼져 오디오 행이 없으므로 봉인 길이는
     * 0 이다 — 길이 계산은 `RecordingUsageHandlerIT`·`RecordingUsageCloseHandlerIT` 가 본다.
     */
    @Test
    fun `집행 공간에서 전사를 시작하면 녹음 중으로 보이고 stop 으로 끝내면 봉인 길이로 정산하고 녹음 중 표시가 사라진다`() {
        val 공간 = 결제.결제_집행_공간을_만든다()
        val 사용자 = 결제.구성원을_만든다(공간, WorkspaceMemberRole.MEMBER)
        val 노트ID = 노트.노트를_만든다(사용자, 노트.프로젝트를_만든다(공간, "출시"), "주간 회의")
        MockSoniox.server.enqueueTranscript(emptyList(), "사용량 구간")

        val 세션ID = 전사.전사를_시작한다(사용자, 노트ID)
        결제.녹음_사용량을_조회한다(사용자, 공간)
            .statusCode(200)
            .body("data.enforced", equalTo(true))
            .body("data.periodKind", equalTo("FREE"))
            .body("data.reservedSamples", greaterThan(0))

        전사.접속한다(사용자, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))
            연결.끝낸다()
            연결.받는다("final")
            연결.받는다("completed")
        }
        전사.세션이_상태가_되기를_기다린다(사용자, 세션ID, "COMPLETED")

        결제.녹음_사용량을_조회한다(사용자, 공간)
            .statusCode(200)
            .body("data.usedSamples", equalTo(0))
            .body("data.reservedSamples", equalTo(0))
    }
}
