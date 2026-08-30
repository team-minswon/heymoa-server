package com.heymoa.note.application

import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 계정을 이 회의의 참여 기록으로 바꾼다. **없으면 만든다.**
 *
 * 화자 지정의 후보가 「이 회의의 참여자」에서 **워크스페이스 사람 전체**로 넓어지면서 생긴
 * 자리다. 참여자가 아닌 사람을 화자로 고를 수 있게 됐는데, 그 사람에게는 화자 지정이 가리킬
 * 참여 기록이 아직 없다.
 *
 * 계정([resolveOrJoin])과 임시 참여자([resolveOrJoinGuest]) **둘 다** 같은 규칙을 쓴다.
 *
 * **web 이 두 요청으로 나누지 않는다.** 나누면 ① 참여자 전체 교체 ② 화자 지정이 되는데,
 * 전체 교체는 남길 사람까지 전부 실어 보내는 요청이라 그 사이에 다른 사람이 참여자를 고치면
 * 덮어쓴다. 그리고 ①만 성공하면 **참여자만 늘고 화자는 안 붙은** 상태가 남는다.
 */
@Component
class NoteParticipantJoinHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val participantRepository: NoteParticipantRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * [targetUserId]의 참여 기록 id 를 돌려준다. 참여자가 아니면 **워크스페이스 멤버인지 보고
     * 참여자로 넣는다.**
     *
     * 워크스페이스 멤버도 이 회의의 참여자도 아니면 [ParticipantNotInNoteException] 이다 —
     * 참여 기록 id 로 가리켰는데 이 회의 것이 아닐 때와 **같은 오류를 쓴다.** 둘 다 「그 사람은
     * 못 고른다, 목록을 다시 읽어라」로 화면이 할 일이 같다.
     *
     * **순서가 이렇다는 것이 규칙이다** — 워크스페이스를 떠난 사람이라도 이미 이 회의의
     * 참여자면 첫 조회에서 걸려 그대로 쓴다. [ReplaceNoteParticipantsService] 가 전체 교체에서
     * 쓰는 기준과 같다: 기록은 지키되 새로 붙이는 길은 멤버에게만 연다.
     */
    // **이 회의의 참여 기록을 그대로 쓴다.** 임시 참여자 것이면 그 행을 잠근다 — 삭제가 그
    // 행을 지우면 참여 기록이 `ON DELETE CASCADE` 로 사라져, 뒤이어 그것을 가리키는 화자
    // 지정이 FK 위반 500 으로 끝난다.
    //
    // **잠그는 순서는 `회의 → 임시 참여자` 다.** 부르는 쪽이 이미 회의를 잠근 뒤에 온다.
    fun resolveExisting(callerId: String, noteId: String, participantId: String): String {
        val participant = participantRepository.findByNoteIdAndId(noteId, participantId)
            ?: throw ParticipantNotInNoteException()
        val guestId = participant.guestId
        if (guestId != null) {
            val project = noteAccessHandler.requireNoteProjectForUpdate(callerId, noteId)
            workspaceGuestRepository
                .findAllByWorkspaceIdAndIdInForUpdate(project.workspaceId, listOf(guestId))
                .ifEmpty { throw ParticipantNotInNoteException() }
        }
        return requireNotNull(participant.id) { "참여 기록 ID가 없습니다." }
    }

    fun resolveOrJoin(callerId: String, noteId: String, targetUserId: String): String {
        participantRepository.findByNoteIdAndUserId(noteId, targetUserId)?.id?.let { return it }

        // **노트를 잠근다.** 참여자 전체 교체가 같은 락을 잡으므로(`requireNoteProjectForUpdate`),
        // 「방금 만든 참여 기록을 저쪽 DELETE 가 가져가는」 순서가 안 생긴다. 워크스페이스 id 도
        // 여기서 나온다 — 아래 멤버십 확인이 그것을 쓴다.
        //
        // 참여자였으면 위에서 이미 돌아갔으므로 이 락은 **실제로 넣을 때만** 잡는다.
        val project = noteAccessHandler.requireNoteProjectForUpdate(callerId, noteId)

        // 잠그기 전에 읽은 값이라 다시 본다. 같은 사람을 두 요청이 동시에 고르면 둘 다 없다고
        // 읽고 둘 다 INSERT 해서 `uk_note_participants_note_user` 가 500 을 낸다.
        participantRepository.findByNoteIdAndUserId(noteId, targetUserId)?.id?.let { return it }

        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, targetUserId)
            ?: throw ParticipantNotInNoteException()

        val joined = participantRepository
            .saveAll(listOf(NoteParticipant.member(noteId, targetUserId)))
            .single()
        log.info(
            "화자 지정이 참여자를 함께 등록했습니다: noteId={}, targetUserId={}, by={}",
            noteId,
            targetUserId,
            callerId,
        )
        return requireNotNull(joined.id) { "저장된 참여 기록 ID가 없습니다." }
    }

    /**
     * [resolveOrJoin]의 계정 없는 짝. 이 워크스페이스의 임시 참여자가 아니면
     * [ParticipantNotInNoteException] 이다.
     *
     * **임시 참여자 행을 잠그고 넣는다.** 연동과 삭제가 계획을 세운 뒤 그 행을 지우는데,
     * 그러면 참여 기록이 `ON DELETE CASCADE` 로 함께 사라진다. 잠그지 않으면 그 사이에 넣은
     * 참여 기록이 **계획에 없는 채로 조용히 삭제되고 두 요청 모두 성공으로 답한다.**
     */
    fun resolveOrJoinGuest(callerId: String, noteId: String, targetGuestId: String): String {
        // **이미 있어도 그냥 돌려주지 않는다.** 그 참여 기록은 임시 참여자 것이라, 삭제가
        // 그 행을 지우면 `ON DELETE CASCADE` 로 함께 사라진다. 잠그지 않고 돌려주면 뒤이어
        // 그것을 가리키는 화자 지정이 **사라진 행을 참조해 FK 위반 500** 으로 끝난다.
        val project = noteAccessHandler.requireNoteProjectForUpdate(callerId, noteId)
        workspaceGuestRepository
            .findAllByWorkspaceIdAndIdInForUpdate(project.workspaceId, listOf(targetGuestId))
            .ifEmpty { throw ParticipantNotInNoteException() }

        participantRepository.findByNoteIdAndGuestId(noteId, targetGuestId)?.id?.let { return it }

        val joined = participantRepository
            .saveAll(listOf(NoteParticipant.guest(noteId, targetGuestId)))
            .single()
        log.info(
            "화자 지정이 임시 참여자를 함께 등록했습니다: noteId={}, targetGuestId={}, by={}",
            noteId,
            targetGuestId,
            callerId,
        )
        return requireNotNull(joined.id) { "저장된 참여 기록 ID가 없습니다." }
    }
}
