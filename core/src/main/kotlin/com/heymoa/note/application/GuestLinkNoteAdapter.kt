package com.heymoa.note.application

import com.heymoa.workspace.application.GuestLinkNotePort
import org.springframework.stereotype.Component

/** 임시 참여자 연동의 노트 쪽 구현 (APP-967). 동작은 연동 서비스가 직접 부르던 것과 같다. */
@Component
class GuestLinkNoteAdapter(
    private val noteRepository: NoteRepository,
    private val participantRepository: NoteParticipantRepository,
) : GuestLinkNotePort {
    override fun lockNotes(noteIds: Collection<String>) {
        noteRepository.findAllByIdInForUpdate(noteIds)
    }

    override fun deleteParticipants(participantIds: Collection<String>) {
        participantRepository.deleteAllByIdIn(participantIds)
        participantRepository.flush()
    }

    override fun linkParticipantsToAccount(participantIds: Collection<String>, userId: String) {
        participantRepository.saveAll(
            participantRepository.findAllByIdIn(participantIds).onEach {
                it.linkToAccount(userId)
            },
        )
    }
}
