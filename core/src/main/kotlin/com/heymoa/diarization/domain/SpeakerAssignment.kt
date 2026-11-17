package com.heymoa.diarization.domain

class SpeakerAssignment private constructor(
    val id: String?,
    val noteId: String,
    val speakerLabel: String,
    participantId: String?,
    editedByUserId: String,
) {
    var participantId: String? = participantId
        private set

    var editedByUserId: String = editedByUserId
        private set

    fun assignTo(participantId: String?, editedByUserId: String) {
        this.participantId = participantId
        this.editedByUserId = editedByUserId
    }

    companion object {
        fun create(noteId: String, speakerLabel: String, participantId: String?, editedByUserId: String) =
            SpeakerAssignment(null, noteId, speakerLabel, participantId, editedByUserId)

        fun restore(id: String, noteId: String, speakerLabel: String, participantId: String?, editedByUserId: String) =
            SpeakerAssignment(id, noteId, speakerLabel, participantId, editedByUserId)
    }
}
