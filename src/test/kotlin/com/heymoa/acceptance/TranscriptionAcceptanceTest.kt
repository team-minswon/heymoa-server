package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.NoteSteps
import com.heymoa.support.acceptance.TranscriptionSteps
import com.heymoa.support.acceptance.WorkspaceSteps
import com.heymoa.support.elevenlabs.MockElevenLabs
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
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
    private val 워크스페이스: WorkspaceSteps,
    private val 노트: NoteSteps,
    private val 전사: TranscriptionSteps,
) : AbstractAcceptanceTest() {
    @Test
    fun `전사한 음성은 노트 전사문으로 남고 세션은 완료된다`() {
        val (사용자, 노트ID) = 회의_노트를_준비한다("기록자", "recorder@example.com")
        MockElevenLabs.server.enqueueTranscript(listOf("오늘 ", "오늘 회의"), "오늘 회의")
        val 세션ID = 전사.전사를_시작한다(사용자, 노트ID)

        전사.접속한다(사용자, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))
            연결.확정을_요청한다()

            assertThat(연결.받는다("partial")["text"].asText()).isEqualTo("오늘 ")
            assertThat(연결.받는다("partial")["text"].asText()).isEqualTo("오늘 회의")
            assertThat(연결.받는다("final")["startedAtMs"].asLong()).isZero()

            연결.끝낸다()
            assertThat(연결.받는다("completed")["sessionId"].asText()).isEqualTo(세션ID)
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
        assertThat(MockElevenLabs.server.receivedMessages().map { it["message_type"].asText() })
            .containsOnly("input_audio_chunk")
    }

    @Test
    fun `완료한 노트를 다시 전사하면 새 세션이 붙고 전사문이 이어진다`() {
        val (사용자, 노트ID) = 회의_노트를_준비한다("재개자", "resumer@example.com")

        val 첫_세션ID = 한_구간을_전사한다(사용자, 노트ID, "첫 번째 구간")
        val 두번째_세션ID = 한_구간을_전사한다(사용자, 노트ID, "두 번째 구간")

        assertThat(두번째_세션ID).isNotEqualTo(첫_세션ID)
        전사.전사문을_조회한다(사용자, 노트ID)
            .statusCode(200)
            .body("data.segments.size()", equalTo(2))
            .body("data.segments[0].text", equalTo("첫 번째 구간"))
            .body("data.segments[1].text", equalTo("두 번째 구간"))
    }

    private fun 회의_노트를_준비한다(이름: String, 이메일: String): Pair<User, String> {
        val 사용자 = 워크스페이스.사용자를_만든다(이름, 이메일)
        val 제품팀 = 워크스페이스.워크스페이스를_만든다("제품팀")
        워크스페이스.참여시킨다(제품팀, 사용자, WorkspaceMemberRole.MEMBER)
        val 출시 = 노트.프로젝트를_만든다(제품팀, "출시")
        return 사용자 to 노트.노트를_만든다(사용자, 출시, "주간 회의")
    }

    /** 세션을 하나 열어 한 구간을 확정하고 정상 종료한다. 세션 ID를 돌려준다. */
    private fun 한_구간을_전사한다(사용자: User, 노트ID: String, 전사문: String): String {
        MockElevenLabs.server.enqueueTranscript(emptyList(), 전사문)
        val 세션ID = 전사.전사를_시작한다(사용자, 노트ID)
        전사.접속한다(사용자, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))
            연결.확정을_요청한다()
            연결.받는다("final")
            연결.끝낸다()
            연결.받는다("completed")
        }
        전사.세션이_상태가_되기를_기다린다(사용자, 세션ID, "COMPLETED")
        return 세션ID
    }
}
