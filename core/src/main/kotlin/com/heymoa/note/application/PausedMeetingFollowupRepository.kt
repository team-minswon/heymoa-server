package com.heymoa.note.application

import com.heymoa.note.application.dto.FollowupBacklog
import com.heymoa.note.application.dto.NewPausedMeetingFollowup
import com.heymoa.note.application.dto.PauseResumeGap
import com.heymoa.note.application.dto.PausedMeetingCandidate
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.PausedMeetingFollowup
import com.heymoa.note.domain.PausedMeetingSessionState
import java.time.Instant

/** 중지 회의 후속 행(`paused_meeting_followups`)과 운영 플래그 표(`followup_operational_flags`). */
interface PausedMeetingFollowupRepository {
    fun findCandidates(): List<PausedMeetingCandidate>

    /** `(note_id, pause_session_id)` 가 이미 있으면 0 이다(`ON CONFLICT DO NOTHING`). */
    fun insertIfAbsent(row: NewPausedMeetingFollowup, now: Instant): Int

    /** 중지 세션보다 늦게 녹음이 시작된 세션이 있는 열린 행을 `superseded` 로 닫는다. 닫은 행 수. */
    fun closeSuperseded(now: Instant): Int

    /** [queuedBefore] 보다 먼저 찍힌 접수 표식이 남은 행을 [FollowupBacklog.staleQueuedCount] 로 센다. */
    fun reminderBacklog(now: Instant, queuedBefore: Instant): FollowupBacklog

    fun findPauseResumeGaps(since: Instant): List<PauseResumeGap>

    /** 플래그 키 → (켜짐, 시각 값). 행이 없는 키는 빠진다. */
    fun findFlags(): Map<String, Pair<Boolean?, Instant?>>

    /** `eligible_since` 를 없을 때만 넣는다. 있으면 그대로 두고 0 이다. */
    fun insertEligibleSinceIfAbsent(eligibleSince: Instant, now: Instant): Int

    /**
     * 접수할 차례인 메일 축의 (행 id, 노트 id). 열린 행의 `PENDING`·미접수·다음 시도 도래 행이고 **가장 오래 기다린 행부터**다
     * (리마인더는 `reminder_due_at`, 안내는 `auto_ended_at`). 잠그지 않는다 — 부르는 쪽이 행마다 노트 → 행 순서로 잠근다.
     */
    fun findDueMails(kind: FollowupMail, now: Instant, limit: Int): List<FollowupRef>

    /** 접수 표식이 [before] 보다 오래된 메일 축(큐에서 사라졌거나 DLQ 로 간 메시지). */
    fun findStaleQueued(kind: FollowupMail, before: Instant, limit: Int): List<FollowupRef>

    /** 리마인더가 마감되고 기한이 지난 자동 종료 대기 행. 가장 오래 기다린 순(`auto_end_due_at`)이다. 잠그지 않는다. */
    fun findDueAutoEnds(now: Instant, limit: Int): List<FollowupRef>

    /** 행 잠금(`FOR UPDATE`). 노트를 먼저 잠근 뒤 부른다. */
    fun findByIdForUpdate(id: String): PausedMeetingFollowup?

    /** 노트의 열린 행 중 가장 최근 중지의 것(노트 응답). 없으면 null. */
    fun findLatestByNoteId(noteId: String): PausedMeetingFollowup?

    /** 바뀔 수 있는 열을 모두 쓴다. 잠근 인스턴스를 바꾼 뒤 부른다. */
    fun update(row: PausedMeetingFollowup, now: Instant)

    fun sessionState(noteId: String, pauseSessionId: String): PausedMeetingSessionState

    /** 자동 종료한 지 [before] 가 지났는데 분석 요청 행이 없는 노트 수. 종료 완료와 접수 완료의 차이를 본다. */
    fun countAutoEndedWithoutAnalysis(before: Instant): Long
}

data class FollowupRef(val id: String, val noteId: String)
