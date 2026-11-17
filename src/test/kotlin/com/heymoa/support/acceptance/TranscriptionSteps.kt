package com.heymoa.support.acceptance

import com.heymoa.support.soniox.MockSoniox
import com.heymoa.support.stomp.TranscriptionSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import com.heymoa.user.domain.User
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.util.concurrent.TimeUnit

@Component
class TranscriptionSteps(private val auth: AcceptanceAuth, private val socketClient: TranscriptionSocketClient) {
    fun 전사를_시작한다(사용자: User, 노트ID: String): String = auth.로그인한(사용자)
        .post("/v1/notes/$노트ID/transcription-sessions")
        .then()
        .statusCode(201)
        .extract()
        .path("data.sessionId")

    fun 접속한다(사용자: User, 세션ID: String): 전사연결 = 전사연결(socketClient.connect(세션ID, auth.인증쿠키(사용자)), 세션ID)

    fun 한_구간을_전사한다(사용자: User, 노트ID: String, 전사문: String): String {
        MockSoniox.server.enqueueTranscript(emptyList(), 전사문)
        val 세션ID = 전사를_시작한다(사용자, 노트ID)
        접속한다(사용자, 세션ID).use { 연결 ->
            연결.연결됐다()
            연결.음성을_보낸다(byteArrayOf(0, 0, 1, 0))
            연결.끝낸다()
            연결.받는다("final")
            연결.받는다("completed")
        }
        세션이_상태가_되기를_기다린다(사용자, 세션ID, "COMPLETED")
        return 세션ID
    }

    fun 세션을_조회한다(사용자: User, 세션ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/transcription-sessions/$세션ID")
        .then()

    fun 전사문을_조회한다(사용자: User, 노트ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/transcript")
        .then()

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

class 전사연결(private val socket: TranscriptionSocket, private val 세션ID: String) : AutoCloseable {
    fun 연결됐다() {
        assertThat(받는다("connected")["sessionId"].asString()).isEqualTo(세션ID)
    }

    fun 음성을_보낸다(pcm: ByteArray) = socket.sendAudio(세션ID, pcm)

    fun 발화한다(전사문: String, 시작ms: Long, 종료ms: Long) = MockSoniox.server.emitTokens(
        mapOf("text" to 전사문, "start_ms" to 시작ms, "end_ms" to 종료ms, "is_final" to true),
        mapOf("text" to "<end>", "start_ms" to 종료ms, "end_ms" to 종료ms, "is_final" to true),
    )

    fun 끝낸다() = socket.sendStop(세션ID)

    fun 받는다(종류: String): JsonNode = socket.await(종류)

    override fun close() = socket.close()
}
