package com.heymoa.diarization.application

import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.NoteParticipantJoinHandler
import org.springframework.stereotype.Component

@Component
class SpeakerTargetHandler(private val participantJoinHandler: NoteParticipantJoinHandler) {
    fun participantIdOf(userId: String, noteId: String, target: SpeakerTarget): String = when (target) {
        is SpeakerTarget.Participant -> participantJoinHandler.resolveExisting(userId, noteId, target.participantId)
        is SpeakerTarget.User -> participantJoinHandler.resolveOrJoin(userId, noteId, target.userId)
        is SpeakerTarget.Guest -> participantJoinHandler.resolveOrJoinGuest(userId, noteId, target.guestId)
    }
}
