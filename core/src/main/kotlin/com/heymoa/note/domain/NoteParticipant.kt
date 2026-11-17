package com.heymoa.note.domain

import java.time.Instant

class NoteParticipant private constructor(
    val id: String?,
    val noteId: String,
    userId: String?,
    guestId: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var userId: String? = userId
        private set

    var guestId: String? = guestId
        private set

    fun linkToAccount(userId: String) {
        require(guestId != null) { "임시 참여자 기록만 계정과 이을 수 있습니다." }
        this.userId = userId
        this.guestId = null
    }

    init {
        require((userId == null) != (guestId == null)) {
            "참여 기록의 주인은 계정과 임시 참여자 중 하나여야 합니다."
        }
    }

    companion object {
        fun member(noteId: String, userId: String): NoteParticipant = NoteParticipant(
            id = null,
            noteId = noteId,
            userId = userId,
            guestId = null,
            createdAt = null,
            updatedAt = null,
        )

        fun guest(noteId: String, guestId: String): NoteParticipant = NoteParticipant(
            id = null,
            noteId = noteId,
            userId = null,
            guestId = guestId,
            createdAt = null,
            updatedAt = null,
        )

        fun restore(
            id: String,
            noteId: String,
            userId: String?,
            guestId: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): NoteParticipant = NoteParticipant(id, noteId, userId, guestId, createdAt, updatedAt)
    }
}
