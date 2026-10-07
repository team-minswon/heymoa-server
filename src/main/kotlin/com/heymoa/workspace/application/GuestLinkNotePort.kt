package com.heymoa.workspace.application

/**
 * 임시 참여자 연동이 회의(노트)의 잠금과 참여 기록을 바꾸는 자리 (APP-967).
 *
 * 워크스페이스가 노트를 거꾸로 import 하지 않도록 이쪽이 소유하고 `note` 가 구현한다.
 * 연동은 되돌릴 수 없으므로 **호출 순서(회의 잠금 → 임시 참여자 잠금, 옮기기 → 지우기)는 부르는 쪽이 지킨다.**
 * 구현은 트랜잭션을 열지 않고 부르는 쪽의 한 트랜잭션에 참여한다.
 */
interface GuestLinkNotePort {
    /** 회의를 id 순으로 잠근다. 호출 순서는 `회의 → 임시 참여자` 다. */
    fun lockNotes(noteIds: Collection<String>)

    /**
     * 참여 기록을 지우고 **바로 flush 한다.** 같은 회의에서 한 행을 지우고 다른 행의 주인을 바꾸므로,
     * 사이에 flush 가 없으면 UPDATE 가 DELETE 보다 먼저 나가 `uk_note_participants_note_user` 에 걸린다.
     */
    fun deleteParticipants(participantIds: Collection<String>)

    /** 임시 참여 기록의 주인을 계정으로 바꾼다. 기록 `id` 는 유지된다. */
    fun linkParticipantsToAccount(participantIds: Collection<String>, userId: String)
}
