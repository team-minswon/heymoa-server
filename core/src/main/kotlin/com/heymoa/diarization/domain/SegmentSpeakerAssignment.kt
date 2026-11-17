package com.heymoa.diarization.domain

class SegmentSpeakerAssignment private constructor(
    val id: String?,
    val noteId: String,
    val segmentId: String,
    participantId: String,
    editedByUserId: String,
) {
    var participantId: String = participantId
        private set

    var editedByUserId: String = editedByUserId
        private set

    fun assignTo(participantId: String, editedByUserId: String) {
        this.participantId = participantId
        this.editedByUserId = editedByUserId
    }

    companion object {
        fun create(noteId: String, segmentId: String, participantId: String, editedByUserId: String) =
            SegmentSpeakerAssignment(null, noteId, segmentId, participantId, editedByUserId)

        fun restore(id: String, noteId: String, segmentId: String, participantId: String, editedByUserId: String) =
            SegmentSpeakerAssignment(id, noteId, segmentId, participantId, editedByUserId)
    }
}
