package com.heymoa.note.application

import com.heymoa.note.application.dto.FollowupBacklog
import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.dto.PauseResumeGap
import com.heymoa.note.application.dto.PausedMeetingCandidate
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.PausedMeetingFollowup
import com.heymoa.note.domain.PausedMeetingSessionState
import java.time.Instant

interface PausedMeetingFollowupRepository {
    fun findCandidates(): List<PausedMeetingCandidate>

    /** `(note_id, pause_session_id)` 가 이미 있으면 0 입니다. */
    fun insertIfAbsent(row: NewPausedMeetingFollowup, now: Instant): Int

    fun closeSuperseded(now: Instant): Int

    fun reminderBacklog(now: Instant, queuedBefore: Instant): FollowupBacklog

    fun findPauseResumeGaps(since: Instant): List<PauseResumeGap>

    /** 행이 없는 키는 빠집니다. */
    fun findFlags(): Map<String, Pair<Boolean?, Instant?>>

    /** 있으면 그대로 두고 0 입니다. */
    fun insertEligibleSinceIfAbsent(eligibleSince: Instant, now: Instant): Int

    fun findDueMails(kind: FollowupMail, now: Instant, limit: Int): List<FollowupRef>

    fun findStaleQueued(kind: FollowupMail, before: Instant, limit: Int): List<FollowupRef>

    fun findDueAutoEnds(now: Instant, limit: Int): List<FollowupRef>

    /** 노트를 먼저 잠근 뒤 부릅니다. */
    fun findByIdForUpdate(id: String): PausedMeetingFollowup?

    fun findLatestByNoteId(noteId: String): PausedMeetingFollowup?

    fun update(row: PausedMeetingFollowup, now: Instant)

    fun sessionState(noteId: String, pauseSessionId: String): PausedMeetingSessionState

    fun countAutoEndedWithoutAnalysis(before: Instant): Long
}

data class FollowupRef(val id: String, val noteId: String)
