package com.heymoa.diarization.application

import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.NoteParticipantJoinHandler
import org.springframework.stereotype.Component

@Component
class SpeakerTargetHandler(private val participantJoinHandler: NoteParticipantJoinHandler) {
    /**
     * 어느 열쇠로 받았든 **이 회의의 참여 기록**으로 좁힌다. 참여 기록 id 는 식별자만 있으면 보낼 수 있는 값이라,
     * 이 회의 것인지 확인하는 것이 신뢰 경계다. 계정·임시 참여자는 참여자가 아니면 참여자로 넣는다.
     */
    fun participantIdOf(userId: String, noteId: String, target: SpeakerTarget): String = when (target) {
        is SpeakerTarget.Participant -> participantJoinHandler.resolveExisting(userId, noteId, target.participantId)
        is SpeakerTarget.User -> participantJoinHandler.resolveOrJoin(userId, noteId, target.userId)
        is SpeakerTarget.Guest -> participantJoinHandler.resolveOrJoinGuest(userId, noteId, target.guestId)
    }
}
