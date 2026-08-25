package com.heymoa.note.application

import com.heymoa.note.domain.NoteParticipant

interface NoteParticipantRepository {
    fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant>

    fun findAllByNoteId(noteId: String): List<NoteParticipant>

    fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>)

    /** 그 사람이 이 회의의 참여 기록을 갖고 있나. 화자 연결의 대상이자 권한 판정의 근거다. */
    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant?
}
