package com.heymoa.note.application

import com.heymoa.note.application.dto.NoteParticipantInfo
import org.springframework.stereotype.Component

/** 노트 하나의 참여자를 조회하는 재사용 컴포넌트 (Service → Handler → Dao 단방향 흐름). */
@Component
class NoteParticipantHandler(private val noteQueryDao: NoteQueryDao) {
    fun resolve(noteId: String, participantIds: Collection<String>? = null): List<NoteParticipantInfo> =
        noteQueryDao.findParticipantsByNoteIds(listOf(noteId), participantIds).map { it.toInfo() }
}
