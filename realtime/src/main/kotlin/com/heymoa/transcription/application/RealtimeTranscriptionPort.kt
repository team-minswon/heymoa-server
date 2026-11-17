package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.RealtimeTranscriptionEvent
import com.heymoa.transcription.application.dto.TranscriptionContext

interface RealtimeTranscriptionPort {
    fun connect(
        sampleRate: Int,
        channelCount: Int,
        meeting: TranscriptionContext = TranscriptionContext.EMPTY,
        onEvent: (RealtimeTranscriptionEvent) -> Unit,
    ): RealtimeTranscriptionConnection
}
