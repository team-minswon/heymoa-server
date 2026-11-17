package com.heymoa.note.application

import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class ResolveMeetingAnalysisRequesterHandler(
    private val notes: NoteRepository,
    private val projects: ProjectReader,
    private val members: WorkspaceMemberRepository,
    private val sessions: TranscriptionSessionRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun resolve(note: Note): String? = resolve(note, quiet = false)

    fun peek(note: Note): String? = resolve(note, quiet = true)

    fun peek(noteId: String): String? = notes.findById(noteId)?.let(::peek)

    private fun resolve(note: Note, quiet: Boolean): String? {
        val noteId = requireNotNull(note.id)
        val workspaceId = projects.findById(note.projectId)?.workspaceId ?: return null
        val starter = note.meetingStartedById
        if (starter != null && isMember(workspaceId, starter)) return starter
        val lastRecorder = sessions.findAllByNoteIdOrderByStartedAt(noteId)
            .filter { it.startedAt != null }
            .maxByOrNull { requireNotNull(it.startedAt) }
            ?.startedByUserId
        val resolved = lastRecorder?.takeIf { isMember(workspaceId, it) }
            ?: members.findFirstUserIdByRole(workspaceId, WorkspaceMemberRole.ADMIN)
        if (quiet) return resolved
        if (resolved == null) {
            log.info("회의 분석 요청자 해소 실패: noteId={}, reason={}", noteId, "NO_MEMBER_CANDIDATE")
        } else {
            log.info("회의 분석 요청자 대체: noteId={}, userId={}, reason={}", noteId, resolved, "STARTER_NOT_MEMBER")
        }
        return resolved
    }

    private fun isMember(workspaceId: String, userId: String): Boolean =
        members.findByWorkspaceIdAndUserId(workspaceId, userId) != null
}
