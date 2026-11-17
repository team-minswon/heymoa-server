package com.heymoa.transcription.application

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.TranscriptionSession
import java.time.Duration
import java.time.Instant

sealed interface OpenSessionVerdict {
    data object Reuse : OpenSessionVerdict

    data class Interrupt(val reason: TranscriptionSessionEndReason) : OpenSessionVerdict

    data object RecorderDisconnected : OpenSessionVerdict

    data object AlreadyRecording : OpenSessionVerdict
}

object OpenSessionTakeover {
    fun judge(
        open: TranscriptionSession,
        userId: String,
        clientInstanceId: String?,
        now: Instant,
        abandonAfter: Duration,
    ): OpenSessionVerdict {
        val stale = open.staleReason(now, abandonAfter)
        return when {
            stale != null -> OpenSessionVerdict.Interrupt(stale)

            open.finalChunkSeq != null && open.leaseHeld(now) -> OpenSessionVerdict.AlreadyRecording

            open.startedByUserId == userId && open.status == TranscriptionSessionStatus.READY ->
                OpenSessionVerdict.Reuse

            open.startedByUserId == userId && (!open.leaseHeld(now) || open.openedBy(clientInstanceId)) ->
                OpenSessionVerdict.Interrupt(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)

            open.status == TranscriptionSessionStatus.ACTIVE && !open.leaseHeld(
                now,
            ) -> OpenSessionVerdict.RecorderDisconnected

            else -> OpenSessionVerdict.AlreadyRecording
        }
    }
}
