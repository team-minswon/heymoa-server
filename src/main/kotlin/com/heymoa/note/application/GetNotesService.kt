package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteProjection
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNotesService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteQueryDao: NoteQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, projectId: String): List<NoteProjection> {
        noteAccessHandler.requireProjectMember(userId, projectId)
        return noteQueryDao.findAllByProjectId(projectId)
    }
}
