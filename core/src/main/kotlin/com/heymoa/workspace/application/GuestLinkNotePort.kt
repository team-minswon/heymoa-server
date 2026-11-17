package com.heymoa.workspace.application

interface GuestLinkNotePort {
    fun lockNotes(noteIds: Collection<String>)

    /** 지우고 바로 flush 합니다. 사이에 flush 가 없으면 Hibernate 가 UPDATE 를 DELETE 보다 먼저 내보내 `uk_note_participants_note_user` 에 걸립니다. */
    fun deleteParticipants(participantIds: Collection<String>)

    fun linkParticipantsToAccount(participantIds: Collection<String>, userId: String)
}
