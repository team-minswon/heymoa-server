package com.heymoa.transcription.infra.soniox

import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletionException

class SonioxRealtimeTranscriptionConnection internal constructor(private val webSocket: WebSocket) : AutoCloseable {
    /**
     * **binary frame 으로 그대로 보낸다.** base64 로 감싸지 않는다 — 3분의 4로 부풀고,
     * 상행이 이미 266 kbps 다.
     */
    fun sendAudio(audio: ByteArray) {
        send { webSocket.sendBinary(ByteBuffer.wrap(audio), true) }
    }

    /**
     * **소리가 안 갈 때 연결을 붙잡는다.**
     *
     * 업체는 오디오도 keepalive 도 20초 넘게 안 오면 연결을 닫는다. 브라우저의 망이 끊기면
     * 우리 쪽은 멀쩡한데 보낼 소리만 없어지므로, 그때 이것을 보내야 **세션이 안 죽는다.**
     *
     * 소켓이 죽어 있으면 예외가 난다. 부르는 쪽이 삼킨다 — keepalive 실패로 회의를 끝낼
     * 이유가 없고, 진짜로 끊겼다면 다른 경로가 알아서 잡는다.
     *
     * https://soniox.com/docs/stt/rt/connection-keepalive
     */
    fun keepalive() {
        send { webSocket.sendText(KEEPALIVE_MESSAGE, true) }
    }

    /**
     * **스트림을 끝낸다. 빈 frame 이 종료 신호다.**
     *
     * `{"type":"finalize"}` 로는 안 끝난다 — 그것은 「여기까지 확정하라」이고 `<fin>` 을 줄 뿐,
     * 스트림은 그대로 열려 있어 **`finished` 가 영영 안 온다.** 실제로 그렇게 보내고 있었고,
     * 중지할 때마다 10초를 기다렸다가 실패했다.
     *
     * 빈 frame 을 받으면 업체는 남은 응답과 `finished` 를 보내고 소켓을 닫는다.
     *
     * https://soniox.com/docs/stt/api-reference/websocket-api
     */
    fun finish() {
        send { webSocket.sendText("", true) }
    }

    override fun close() {
        webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "")
    }

    private companion object {
        const val KEEPALIVE_MESSAGE = """{"type":"keepalive"}"""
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
