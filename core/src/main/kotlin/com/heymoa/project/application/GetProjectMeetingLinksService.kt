package com.heymoa.project.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.dto.ProjectMeetingLinks
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetProjectMeetingLinksService(
    private val access: NoteAccessHandler,
    private val links: ProjectMeetingLinksHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, projectId: String, noteId: String?): ProjectMeetingLinks {
        access.requireProjectMember(userId, projectId)
        return links.read(projectId, noteId)
    }
}
