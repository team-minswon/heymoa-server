package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Component

/** 호출자가 원본 전체를 읽는 REPEATABLE_READ 트랜잭션을 제공합니다. */
@Component
class ReadMeetingAnalysisSourceHandler(
    private val access: NoteAccessHandler,
    private val projects: ProjectReader,
    private val sourceDao: MeetingAnalysisSourceQueryDao,
    private val tasks: MeetingTaskStatusQueryDao,
    private val properties: AnalysisProperties,
) {
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisSource {
        val note = access.requireNoteMember(userId, noteId)
        val project = projects.findById(note.projectId) ?: throw ProjectNotFoundException()
        return MeetingAnalysisSource(
            noteId = noteId,
            projectId = note.projectId,
            workspaceId = project.workspaceId,
            approvalVersion = project.approvalVersion,
            meetingStatus = note.meetingStatus,
            meetingEndedAt = note.meetingEndedAt,
            language = note.language,
            contents = sourceDao.findByNoteId(noteId),
            taskStatuses = if (properties.finalSummaryInputs) tasks.findByNoteIds(listOf(noteId)) else emptyMap(),
        )
    }
}
