package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionStreamEvent

/** 부착 하나가 말을 내보내는 소켓. */
interface TranscriptionAttachmentSink {
    fun emit(event: TranscriptionStreamEvent)

    /** 소켓을 닫는다. 밀려났거나 서버가 내려갈 때 쓴다. */
    fun close()
}
