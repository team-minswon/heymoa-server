package com.heymoa.transcription.infra.soniox

import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletionException

class SonioxRealtimeTranscriptionConnection internal constructor(
    private val webSocket: WebSocket,
    private val codec: SonioxRealtimeMessageCodec,
) : AutoCloseable {
    /**
     * **binary frame 으로 그대로 보낸다.** base64 로 감싸지 않는다 — 3분의 4로 부풀고,
     * 상행이 이미 266 kbps 다.
     */
    fun sendAudio(audio: ByteArray) {
        send { webSocket.sendBinary(ByteBuffer.wrap(audio), true) }
    }

    /** 그때까지를 확정하라. 응답의 `<fin>` 토큰이 drain 이 끝났다는 신호다. */
    fun finalize() {
        send { webSocket.sendText(codec.finalize(), true) }
    }

    override fun close() {
        webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "")
    }

    private fun send(action: () -> java.util.concurrent.CompletableFuture<WebSocket>) {
        try {
            action().join()
        } catch (exception: CompletionException) {
            throw SonioxRealtimeTranscriptionException.Connection(
                "Soniox realtime WebSocket message 전송에 실패했습니다.",
                exception.cause ?: exception,
            )
        }
    }
}
