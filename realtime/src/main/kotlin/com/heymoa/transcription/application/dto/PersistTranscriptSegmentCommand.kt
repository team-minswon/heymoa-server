package com.heymoa.transcription.application.dto

import com.heymoa.transcription.domain.UtteranceAccumulator
import java.time.Instant

data class PersistTranscriptSegmentCommand(
    val sessionId: String,
    val utterance: UtteranceAccumulator.Utterance,
    val receivedAt: Instant,
)
