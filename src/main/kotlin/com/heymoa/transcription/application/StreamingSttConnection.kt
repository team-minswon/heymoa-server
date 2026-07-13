package com.heymoa.transcription.application

interface StreamingSttConnection {
    fun send(audio: ByteArray)

    fun finish()

    fun abort()
}
