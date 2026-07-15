package com.heymoa.transcription.infra.openai

import java.net.http.WebSocket
import java.util.concurrent.CompletionException

class OpenAiRealtimeTranscriptionConnection internal constructor(
    private val webSocket: WebSocket,
    private val codec: OpenAiRealtimeMessageCodec,
) : AutoCloseable {
    fun appendAudio(audio: ByteArray) {
        send(codec.appendAudio(audio))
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
            throw OpenAiRealtimeTranscriptionException.Connection(
                "OpenAI realtime WebSocket message 전송에 실패했습니다.",
                exception.cause ?: exception,
            )
        }
    }
}
