package com.heymoa.note.application

import com.heymoa.note.domain.NoteParticipant

interface NoteParticipantRepository {
    fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant>

    fun findAllByNoteId(noteId: String): List<NoteParticipant>

    fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>)

    fun deleteAllByNoteIdAndGuestIdIn(noteId: String, guestIds: Collection<String>)

    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant?

    fun findByNoteIdAndGuestId(noteId: String, guestId: String): NoteParticipant?

    fun findByNoteIdAndId(noteId: String, participantId: String): NoteParticipant?

    fun findAllByIdIn(participantIds: Collection<String>): List<NoteParticipant>

    fun deleteAllByIdIn(participantIds: Collection<String>)

    /** Hibernate 는 UPDATE 를 DELETE 보다 먼저 내보내므로, 한 행을 지우고 다른 행의 주인을 바꾸는 병합은 사이에 flush 가 없으면 `uk_note_participants_note_user` 에 걸립니다. */
    fun flush()
}
