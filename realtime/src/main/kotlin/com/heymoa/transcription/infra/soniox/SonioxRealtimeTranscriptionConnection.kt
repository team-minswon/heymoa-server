package com.heymoa.transcription.infra.soniox

import com.heymoa.transcription.application.RealtimeTranscriptionConnection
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
) : RealtimeTranscriptionConnection {
    override fun sendAudio(audio: ByteArray) {
        send { webSocket.sendBinary(ByteBuffer.wrap(audio), true) }
        ledger.sent(audio.size.toLong())
    }

    override fun unansweredAudioBytes(): Long = ledger.unanswered.get()

    override fun sentAudioBytes(): Long = ledger.sent.get()

    override fun answeredAudioBytes(): Long = ledger.answered.get()

    /** 업체는 오디오도 keepalive 도 20초 넘게 안 오면 연결을 닫습니다. https://soniox.com/docs/stt/rt/connection-keepalive */
    override fun keepalive() {
        send { webSocket.sendText(KEEPALIVE_MESSAGE, true) }
    }

    /**
     * 빈 frame 이 종료 신호입니다. `{"type":"finalize"}` 는 확정만 하고 스트림을 열어 둬 `finished` 가 안 옵니다.
     * https://soniox.com/docs/stt/api-reference/websocket-api
     */
    override fun finish() {
        send { webSocket.sendText("", true) }
    }

    override fun close() {
        webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "")
    }

    private companion object {
        const val KEEPALIVE_MESSAGE = """{"type":"keepalive"}"""
    }

    /** 업체가 읽기를 멈추면 TCP 창이 찬 뒤로 이 future 가 영영 안 끝나므로 시한을 둡니다. 반쯤 쓴 프레임 뒤로는 이어 쓸 수 없어 넘으면 소켓을 버립니다. */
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

internal class AudioLedger {
    val sent = AtomicLong()

    val unanswered = AtomicLong()

    val answered = AtomicLong()

    fun sent(bytes: Long) {
        sent.addAndGet(bytes)
        unanswered.addAndGet(bytes)
    }

    fun alive() = unanswered.set(0)

    fun heard() = answered.set(sent.get())
}
