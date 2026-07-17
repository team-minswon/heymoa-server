package com.heymoa.transcription.infra.elevenlabs

import java.net.http.WebSocket
import java.util.concurrent.CompletionException

class ElevenLabsRealtimeTranscriptionConnection internal constructor(
    private val webSocket: WebSocket,
    private val codec: ElevenLabsRealtimeMessageCodec,
) : AutoCloseable {
    fun sendAudio(audio: ByteArray) {
        send(codec.inputAudio(audio))
    }

    fun commit() {
        send(codec.commit())
    }

    override fun close() {
        webSocket.sendClose(WebSocket.NORMAL_CLOSURE, "")
    }

    private fun send(payload: String) {
        try {
            webSocket.sendText(payload, true).join()
        } catch (exception: CompletionException) {
            throw ElevenLabsRealtimeTranscriptionException.Connection(
                "ElevenLabs realtime WebSocket message 전송에 실패했습니다.",
                exception.cause ?: exception,
            )
        }
    }
}
