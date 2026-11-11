package com.heymoa.note.application

import com.heymoa.note.application.exception.DemoMeetingDateConflictException
import com.heymoa.note.application.exception.DemoMeetingDateInvalidException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceAccessHandler
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 내부 토큰에 더해 허용 공간과 그 공간의 관리자까지 확인합니다. 시작과 같은 note 잠금에서 고정합니다. */
@Service
class SetDemoMeetingDateService(
    private val access: NoteAccessHandler,
    private val workspaces: WorkspaceAccessHandler,
    private val notes: NoteRepository,
    private val properties: DemoMeetingProperties,
    private val hints: UserEventHints,
    private val clock: Clock,
) {
    @Transactional
    operator fun invoke(userId: String, workspaceId: String, noteId: String, startedAt: Instant): Instant {
        if (workspaceId !in properties.workspaceIds) throw WorkspaceNotFoundException()
        val (note, project) = access.requireNoteWithProjectForUpdate(userId, noteId)
        if (project.workspaceId != workspaceId) throw WorkspaceNotFoundException()
        workspaces.requireAdmin(workspaceId, userId)
        if (note.meetingStatus != MeetingStatus.NOT_STARTED || note.meetingStartedAt != null) {
            throw DemoMeetingDateConflictException()
        }
        if (startedAt < Instant.EPOCH || startedAt > clock.instant()) throw DemoMeetingDateInvalidException()
        val normalized = startedAt.truncatedTo(ChronoUnit.MICROS)
        note.scheduleBusinessTime(normalized)
        if (!notes.setBusinessTimeIfNotStarted(noteId, normalized)) throw DemoMeetingDateConflictException()
        hints.publishAfterCommit(UserEventHint.NotesChanged(workspaceId, project.id))
        return normalized
    }
}
