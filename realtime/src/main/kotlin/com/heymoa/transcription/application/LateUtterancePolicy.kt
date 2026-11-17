package com.heymoa.transcription.application

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSession
import org.slf4j.event.Level
import java.time.Duration
import java.time.Instant

sealed interface LateUtteranceVerdict {
    data object Accept : LateUtteranceVerdict

    data object AcceptInGrace : LateUtteranceVerdict

    data class Reject(val level: Level) : LateUtteranceVerdict
}

object LateUtterancePolicy {
    fun judge(
        session: TranscriptionSession,
        meetingEnded: Boolean,
        receivedAt: Instant,
        abandonAfter: Duration,
        grace: Duration,
    ): LateUtteranceVerdict = when {
        session.acceptsLateUtterance() -> LateUtteranceVerdict.Accept

        !meetingEnded && session.inLateUtteranceGrace(receivedAt, abandonAfter, grace) ->
            LateUtteranceVerdict.AcceptInGrace

        session.endReason == TranscriptionSessionEndReason.MEETING_ENDED || meetingEnded ->
            LateUtteranceVerdict.Reject(Level.WARN)

        else -> LateUtteranceVerdict.Reject(Level.ERROR)
    }
}
