package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

interface TranscriptionAttachmentSink {
    fun emit(event: TranscriptionStreamEvent)

    fun close()
}
