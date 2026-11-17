package com.heymoa.note.application.dto

import java.time.Instant

data class PausedMeetingCandidate(
    val noteId: String,
    val workspaceId: String,
    val pauseSessionId: String,
    val pausedAt: Instant,
    val recipientUserId: String?,
    val utteranceCount: Long,
)

data class NewPausedMeetingFollowup(
    val noteId: String,
    val pauseSessionId: String,
    val pausedAt: Instant,
    val recipientUserId: String?,
    val reminderDueAt: Instant,
    val baseAutoEndDueAt: Instant,
)

data class PauseResumeGap(val pausedAt: Instant, val resumedAt: Instant?)

data class FollowupBacklog(val overdueCount: Long, val oldestDueAt: Instant?, val staleQueuedCount: Long)

data class PausedMeetingFollowupScan(
    val ran: Boolean,
    val dryRun: Boolean,
    val eligible: Int,
    val created: Int,
    val superseded: Int,
    val excluded: Map<String, Long>,
) {
    companion object {
        val OFF = PausedMeetingFollowupScan(
            ran = false,
            dryRun = false,
            eligible = 0,
            created = 0,
            superseded = 0,
            excluded = emptyMap(),
        )
    }
}

data class FollowupFlags(
    val reminderProduce: Boolean,
    val reminderConsume: Boolean,
    val autoEndExecute: Boolean,
    val eligibleSince: Instant?,
    val analysisReadyProduce: Boolean = false,
)
