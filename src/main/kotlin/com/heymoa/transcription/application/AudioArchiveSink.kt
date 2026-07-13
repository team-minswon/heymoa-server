package com.heymoa.transcription.application

interface AudioArchiveSink {
    fun write(audio: ByteArray)

    fun complete()

    fun abort()
}
