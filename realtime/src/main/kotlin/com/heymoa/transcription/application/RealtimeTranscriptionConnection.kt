package com.heymoa.transcription.application

interface RealtimeTranscriptionConnection : AutoCloseable {
    fun sendAudio(audio: ByteArray)

    fun unansweredAudioBytes(): Long

    fun sentAudioBytes(): Long

    fun answeredAudioBytes(): Long

    fun keepalive()

    fun finish()
}
