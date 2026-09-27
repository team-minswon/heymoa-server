package com.heymoa.transcription.infra.soniox

import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

class SonioxRealtimeTranscriptionConnection internal constructor(
    private val webSocket: WebSocket,
    private val sendTimeout: Duration,
    private val ledger: AudioLedger,
) : AutoCloseable {
    /**
     * **binary frame 으로 그대로 보낸다.** base64 로 감싸지 않는다 — 3분의 4로 부풀고,
     * 상행이 이미 266 kbps 다.
     */
    fun sendAudio(audio: ByteArray) {
        send { webSocket.sendBinary(ByteBuffer.wrap(audio), true) }
        ledger.sent(audio.size.toLong())
    }

    /** 업체가 마지막으로 무엇이든 보낸 뒤로 보낸 오디오 바이트. 연결이 살았는지를 이것으로 본다. */
    fun unansweredAudioBytes(): Long = ledger.unanswered.get()

    /** 이 스트림에 보낸 오디오 바이트. */
    fun sentAudioBytes(): Long = ledger.sent.get()

    /** 업체가 오류 아닌 답을 마지막으로 보냈을 때까지 보낸 오디오 바이트. 0 이면 아직 한 번도 안 들었다. */
    fun answeredAudioBytes(): Long = ledger.answered.get()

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

    /** 여기까지 보낸 소리를 확정하라고 청한다. 업체는 확정 토큰 뒤에 `<fin>` 을 준다. 스트림은 열려 있다. */
    fun finalize() {
        send { webSocket.sendText(FINALIZE_MESSAGE, true) }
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
        const val FINALIZE_MESSAGE = """{"type":"finalize"}"""
    }

    /**
     * **시한을 둔다.** 업체가 읽기를 멈추면 TCP 창이 찬 뒤로 이 future 는 영영 안 끝나고, 부르는
     * 쪽은 세션 lock 을 쥔 채 멈춘다. 넘으면 소켓을 버린다 — 반쯤 쓴 프레임 뒤로는 이어 쓸 수 없다.
     */
    private fun send(action: () -> CompletableFuture<WebSocket>) {
        try {
            action().get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: TimeoutException) {
            webSocket.abort()
            throw SonioxRealtimeTranscriptionException.Connection(
                "Soniox realtime WebSocket message 전송이 ${sendTimeout.toMillis()}ms 안에 끝나지 않았습니다.",
                exception,
            )
        } catch (exception: ExecutionException) {
            throw SonioxRealtimeTranscriptionException.Connection(
                "Soniox realtime WebSocket message 전송에 실패했습니다.",
                exception.cause ?: exception,
            )
        }
    }
}

/** 보낸 소리와 업체의 답. 연결(보냄)과 수신 리스너(답)가 같이 쓴다. */
internal class AudioLedger {
    val sent = AtomicLong()

    /** 마지막 응답 뒤로 보낸 바이트. 업체가 무엇이든 보내면 0 으로 되돌린다. */
    val unanswered = AtomicLong()

    /** 업체가 오류 아닌 답을 보낸 순간까지 보낸 바이트. */
    val answered = AtomicLong()

    fun sent(bytes: Long) {
        sent.addAndGet(bytes)
        unanswered.addAndGet(bytes)
    }

    fun alive() = unanswered.set(0)

    fun heard() = answered.set(sent.get())
}
