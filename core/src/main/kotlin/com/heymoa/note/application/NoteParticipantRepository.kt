package com.heymoa.note.application

import com.heymoa.note.domain.NoteParticipant

interface NoteParticipantRepository {
    /**
     * id 가 없으면 새 행, 있으면 바뀐 주인을 반영한다(`linkToAccount` 뒤). 돌려주는 것은 id 와 감사 시각이 채워진 새
     * 인스턴스이고 넘긴 순서를 지킨다.
     */
    fun saveAll(participants: List<NoteParticipant>): List<NoteParticipant>

    fun findAllByNoteId(noteId: String): List<NoteParticipant>

    fun deleteAllByNoteIdAndUserIdIn(noteId: String, userIds: Collection<String>)

    fun deleteAllByNoteIdAndGuestIdIn(noteId: String, guestIds: Collection<String>)

    /** 그 사람이 이 회의의 참여 기록을 갖고 있나. 화자 연결의 대상이자 권한 판정의 근거다. */
    fun findByNoteIdAndUserId(noteId: String, userId: String): NoteParticipant?

    /** 계정 없는 사람의 짝. 화자 후보가 이 회의 밖의 임시 참여자까지 닿으면서 필요해졌다. */
    fun findByNoteIdAndGuestId(noteId: String, guestId: String): NoteParticipant?

    /** 그 참여 기록이 이 회의의 것인가. 식별자만 있으면 부를 수 있는 자리라 신뢰 경계다. */
    fun findByNoteIdAndId(noteId: String, participantId: String): NoteParticipant?

    fun findAllByIdIn(participantIds: Collection<String>): List<NoteParticipant>

    fun deleteAllByIdIn(participantIds: Collection<String>)

    /**
     * 지금까지의 변경을 DB 에 밀어 넣는다.
     *
     * 연동 병합이 **같은 회의에서 한 행을 지우고 다른 행의 주인을 그 계정으로 바꾼다.**
     * Hibernate 는 UPDATE 를 DELETE 보다 먼저 내보내므로, 사이에 flush 가 없으면
     * `uk_note_participants_note_user` 에 걸린다 (APP-492).
     */
    fun flush()
}
