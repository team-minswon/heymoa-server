package com.heymoa.note.application

import com.heymoa.note.application.dto.FollowupBacklog
import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.dto.PauseResumeGap
import com.heymoa.note.application.dto.PausedMeetingCandidate
import java.time.Instant

/** 중지 회의 후속 행(`paused_meeting_followups`)과 운영 플래그 표(`followup_operational_flags`). */
interface PausedMeetingFollowupRepository {
    fun findCandidates(): List<PausedMeetingCandidate>

    /** `(note_id, pause_session_id)` 가 이미 있으면 0 이다(`ON CONFLICT DO NOTHING`). */
    fun insertIfAbsent(row: NewPausedMeetingFollowup, now: Instant): Int

    /** 중지 세션보다 늦게 녹음이 시작된 세션이 있는 열린 행을 `superseded` 로 닫는다. 닫은 행 수. */
    fun closeSuperseded(now: Instant): Int

    fun reminderBacklog(now: Instant): FollowupBacklog

    fun findPauseResumeGaps(since: Instant): List<PauseResumeGap>

    /** 플래그 키 → (켜짐, 시각 값). 행이 없는 키는 빠진다. */
    fun findFlags(): Map<String, Pair<Boolean?, Instant?>>

    /** `eligible_since` 를 없을 때만 넣는다. 있으면 그대로 두고 0 이다. */
    fun insertEligibleSinceIfAbsent(eligibleSince: Instant, now: Instant): Int
}
