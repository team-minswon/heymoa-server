package com.heymoa.support.acceptance

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.support.soniox.MockSoniox
import com.heymoa.support.stomp.TranscriptionSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import com.heymoa.user.domain.User
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * 실시간 전사에 관한 인수 테스트 단계.
 *
 * 전사는 REST(세션 생성·상태 조회·전사문 조회)와 STOMP(음성·확정·종료)를 **번갈아** 타는 것이
 * 흐름 자체다. 그래서 여기만 프로토콜 둘을 함께 감싼다.
 */
@Component
class TranscriptionSteps(private val auth: AcceptanceAuth, private val socketClient: TranscriptionSocketClient) {
    // ── 실행 ──────────────────────────────────────────────

    /** 전사 세션을 만들고 세션 ID를 돌려준다. */
    fun 전사를_시작한다(사용자: User, 노트ID: String): String = auth.로그인한(사용자)
        .post("/v1/notes/$노트ID/transcription-sessions")
        .then()
        .statusCode(201)
        .extract()
        .path("data.sessionId")

    /** 그 세션에 STOMP로 붙는다. `use { }`로 감싸 반드시 닫는다. */
    fun 접속한다(사용자: User, 세션ID: String): 전사연결 = 전사연결(socketClient.connect(세션ID, auth.인증쿠키(사용자)), 세션ID)

    /**
     * 세션을 하나 열어 한 구간을 확정하고 정상 종료한다. 세션 ID를 돌려준다.
     *
     * 전사가 **전제**인 흐름(회의 종료·분석)이 이걸 그대로 부른다. 전사 자체를 보는 것은
     * `TranscriptionAcceptanceTest`다.
     */
    fun 한_구간을_전사한다(사용자: User, 노트ID: String, 전사문: String): String {
        MockSoniox.server.enqueueTranscript(emptyList(), 전사문)
        val 세션ID = 전사를_시작한다(사용자, 노트ID)
        접속한다(사용자, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))
            // 확정 요청이 사라졌다 (APP-416). 남은 오디오는 stop 이 확정하므로 final 이 그 뒤에 온다
            연결.끝낸다()
            연결.받는다("final")
            연결.받는다("completed")
        }
        세션이_상태가_되기를_기다린다(사용자, 세션ID, "COMPLETED")
        return 세션ID
    }

    // ── 확인 ──────────────────────────────────────────────

    fun 세션을_조회한다(사용자: User, 세션ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/transcription-sessions/$세션ID")
        .then()

    fun 전사문을_조회한다(사용자: User, 노트ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/transcript")
        .then()

    /**
     * 세션이 그 상태가 될 때까지 기다린다.
     *
     * `completed` STOMP event를 받은 시점과 세션 상태가 커밋된 시점이 같지 않다. 바로 조회하면
     * 드물게 이전 상태를 본다.
     */
    fun 세션이_상태가_되기를_기다린다(사용자: User, 세션ID: String, 상태: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (System.nanoTime() < deadline) {
            val 응답 = 세션을_조회한다(사용자, 세션ID).extract()
            if (응답.path<String>("data.status") == 상태) return
            Thread.sleep(50)
        }
        error("전사 세션이 $상태 상태가 되지 않았습니다.")
    }
}

/**
 * 세션 하나에 붙은 STOMP 연결.
 *
 * 세션 ID를 이미 알고 있으므로 흐름 안에서 매번 다시 넘기지 않는다 — 인수 테스트가 보는 것은
 * 프레임 하나하나가 아니라 순서다.
 */
class 전사연결(private val socket: TranscriptionSocket, private val 세션ID: String) : AutoCloseable {
    fun 연결됐다() {
        assertThat(받는다("connected")["sessionId"].asText()).isEqualTo(세션ID)
    }

    fun 음성을_보낸다(pcm: ByteArray) = socket.sendAudio(세션ID, pcm)

    /**
     * 업체가 발화 하나를 확정해 내보낸다. **브라우저가 확정 시점을 정하지 않는다** (APP-416) —
     * 업체가 발화 끝(`<end>`)을 스스로 낸다.
     *
     * 시각을 받는 이유는 화자 분리 때문이다. 대본(`enqueueTranscript`)은 토큰을 전부 0ms 로
     * 내서 발화 둘이 같은 자리에 겹친다 — 그러면 「어느 화자가 어느 발화에 붙었나」를 못 본다.
     */
    fun 발화한다(전사문: String, 시작ms: Long, 종료ms: Long) = MockSoniox.server.emitTokens(
        mapOf("text" to 전사문, "start_ms" to 시작ms, "end_ms" to 종료ms, "is_final" to true),
        mapOf("text" to "<end>", "start_ms" to 종료ms, "end_ms" to 종료ms, "is_final" to true),
    )

    fun 끝낸다() = socket.sendStop(세션ID)

    fun 받는다(종류: String): JsonNode = socket.await(종류)

    override fun close() = socket.close()
}
