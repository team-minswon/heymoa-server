package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteAutoEndInfo
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import java.time.Instant

data class NoteResponse(
    val noteId: String,
    val projectId: String,
    val workspaceId: String,
    val projectName: String,
    val title: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val meetingStatus: MeetingStatus,
    val meetingStartedAt: Instant?,
    val meetingEndedAt: Instant?,
    val recordedDurationMs: Long,
    val activeSessionStartedAt: Instant?,
    /** `PAUSED` 노트에서만 있습니다(목록 항목의 `pausedAt` 과 같은 정의). */
    val pausedAt: Instant?,
    val meetingStartedBy: NoteUserResponse?,
    val participants: List<NoteParticipantResponse>,
    val contextTopic: String?,
    val contextBackground: String?,
    /** 후속 행이 없거나 사람이 종료한 노트는 null 입니다. */
    val autoEnd: NoteAutoEndResponse?,
) {
    companion object {
        fun from(result: NoteResult): NoteResponse = NoteResponse(
            result.noteId,
            result.projectId,
            result.workspaceId,
            result.projectName,
            result.title,
            result.createdAt,
            result.updatedAt,
            result.meetingStatus,
            result.meetingStartedAt,
            result.meetingEndedAt,
            result.recordedDurationMs,
            result.activeSessionStartedAt,
            result.pausedAt,
            result.meetingStartedBy?.let { NoteUserResponse.from(it) },
            result.participants.map(NoteParticipantResponse::from),
            result.contextTopic,
            result.contextBackground,
            result.autoEnd?.let(NoteAutoEndResponse::from),
        )
    }
}

/**
 * 예고된 중지 중 노트면 [scheduledAt] 만, 시스템이 종료한 노트면 [endedBy]·[reason]·[pausedAt]·[pausedBusinessDays] 가 있습니다.
 * [scheduledAt] 은 사용자에게 약속한 값이라 뒤로만 움직입니다.
 */
data class NoteAutoEndResponse(
    val scheduledAt: Instant?,
    val endedBy: MeetingEndedBy?,
    val reason: MeetingEndReason?,
    val pausedAt: Instant?,
    val pausedBusinessDays: Int?,
) {
    companion object {
        fun from(info: NoteAutoEndInfo) =
            NoteAutoEndResponse(info.scheduledAt, info.endedBy, info.reason, info.pausedAt, info.pausedBusinessDays)
    }
}
