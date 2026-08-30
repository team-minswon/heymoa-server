package com.heymoa.workspace.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.workspace.application.dto.GuestLinkNote
import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.heymoa.workspace.application.dto.GuestLinkResult
import com.heymoa.workspace.application.exception.ConcurrentGuestLinkException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceGuest
import org.springframework.stereotype.Component

/**
 * 연동이 무엇을 바꾸고 무엇을 건너뛸지 정한다 (APP-492).
 *
 * **미리보기와 실행이 이 판정을 공유한다.** 각자 판정하면 「바뀔 회의」와 「바뀐 회의」가
 * 어긋나는데, 연동은 되돌릴 수 없어 사후에 고칠 방법이 없다. `Service` 가 아니라 `Handler` 인
 * 이유가 그것이다 — 유스케이스가 아니라 둘이 나눠 쓰는 조각이다 (rule `architecture`).
 */
@Component
class WorkspaceGuestLinkHandler(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val workspaceGuestLinkQueryDao: WorkspaceGuestLinkQueryDao,
    private val noteRepository: NoteRepository,
) {
    /**
     * ADMIN 인지, 그 임시 참여자가 이 워크스페이스 것인지, 대상이 이 워크스페이스 멤버인지
     * 확인하고 계획을 세운다. 셋 다 식별자만 있으면 부를 수 있는 값이라 신뢰 경계다.
     */
    fun plan(
        workspaceId: String,
        actorUserId: String,
        guestId: String,
        targetUserId: String,
        /**
         * 이 임시 참여자 행을 **잠그고** 읽나. 실행만 `true` 다.
         *
         * 실행은 계획을 세운 뒤 마지막에 이 행을 지우고, 그러면 참여 기록이 CASCADE 로 함께
         * 사라진다. 그 사이 다른 요청이 이 사람을 새 회의에 넣으면 **계획에 없는 참여 기록이
         * 조용히 삭제된다** — 두 요청 모두 성공으로 답한다.
         *
         * 미리보기는 아무것도 안 지우므로 잠글 이유가 없고, `readOnly` 트랜잭션이라 잠글
         * 수도 없다(Postgres 가 `SELECT ... FOR NO KEY UPDATE` 를 거절한다).
         */
        lockGuest: Boolean = false,
    ): GuestLinkPlan {
        workspaceAccessHandler.requireAdmin(workspaceId, actorUserId)

        // **잠그는 순서는 `회의 → 임시 참여자` 다.** 반대로 잡으면 임시 참여자 전체 교체와
        // 정확히 엇갈린다 — 저쪽은 노트를 잠그고 그다음 이 행을 기다린다
        // (`ReplaceNoteGuestParticipantsService`). `guestIds=[]` 로 빼기만 해도 그렇다.
        // 순서가 반대인 두 경로는 회의 id 를 아무리 정렬해도 안 풀린다.
        //
        // 그런데 잠글 회의를 알려면 이 사람을 먼저 읽어야 한다. 그래서 **읽기는 안 잠그고**
        // 하고, 잠그는 것만 회의 뒤로 미룬다.
        val guest = workspaceGuestRepository.findById(guestId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException("워크스페이스 멤버가 아닙니다: userId=$targetUserId")

        // **모든 회의가 합쳐진다.**
        //
        // APP-492 는 양쪽이 서로 다른 화자에 붙어 있으면 그 회의를 건너뛰었다 — 합치면 한
        // 사람이 두 화자가 되는데 `uk_speaker_assignments_note_participant` 가 그것을 막았기
        // 때문이다. 「어느 쪽이 맞는지 사람이 판단한다」는 규칙은 그 제약이 만든 것이지 제품이
        // 원한 것이 아니었다.
        //
        // V41 이 그 유니크를 떼면서 건너뛸 이유가 사라졌다. pyannote 가 한 사람을 둘로 쪼갠
        // 회의가 정확히 그 모양이라, 건너뛰면 연동이 풀려던 바로 그 상황을 못 고친다.
        val changed = workspaceGuestLinkQueryDao.findLinkPlan(guestId, targetUserId)
        if (!lockGuest) {
            return GuestLinkPlan(guest = guest, targetUserId = targetUserId, changed = changed)
        }

        // **실행은 회의를 먼저, 그다음 이 사람을 잠그고 다시 판정한다.**
        //
        // 회의를 안 잠그면 「이 회의에 그 계정의 참여 기록이 없다」는 판정이 실행까지 유지되지
        // 않는다. 그 사이 참여자 전체 교체가 같은 회의에 그 계정을 넣으면, 실행이 옛 판정대로
        // 임시 기록의 주인까지 그 계정으로 바꿔 `uk_note_participants_note_user` 에 걸리고
        // **연동 전체가 500 으로 롤백된다.**
        noteRepository.findAllByIdInForUpdate(changed.map { it.noteId }.toSet())

        // 회의를 다 잡은 뒤에 이 사람을 잠근다. 여기서부터 **회의 집합이 안 늘어난다** —
        // 기존 임시 참여자를 새 회의에 넣는 두 경로(`ReplaceNoteGuestParticipantsService` ·
        // `NoteParticipantJoinHandler.resolveOrJoinGuest`)가 둘 다 이 행을 잠그기 때문이다.
        workspaceGuestRepository.findByIdForUpdate(guestId)
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

        // 잠근 뒤에 다시 읽는다. 잠그기 전 판정은 위 창을 지난 값이다.
        val locked = workspaceGuestLinkQueryDao.findLinkPlan(guestId, targetUserId)

        // **회의가 늘었으면 물러난다.** 읽는 것과 회의를 잠그는 것 사이에 누가 이 사람을 새
        // 회의에 넣었다는 뜻인데, 그 회의는 안 잠겨 있다. 여기서 더 잠그면 `사람 → 회의` 가
        // 되어 방금 없앤 엇갈림이 되살아난다. **다시 부르면 그 회의까지 포함해 잠근다.**
        val grown = locked.map { it.noteId }.toSet() - changed.map { it.noteId }.toSet()
        if (grown.isNotEmpty()) {
            throw ConcurrentGuestLinkException(
                "연동 중에 이 임시 참여자가 다른 회의에 추가됐습니다. 다시 시도해 주세요: noteIds=$grown",
            )
        }

        return GuestLinkPlan(guest = guest, targetUserId = targetUserId, changed = locked)
    }

    data class GuestLinkPlan(
        val guest: WorkspaceGuest,
        val targetUserId: String,
        val changed: List<GuestLinkPlanProjection>,
    ) {
        fun toResult(): GuestLinkResult = GuestLinkResult(
            changedNoteCount = changed.size.toLong(),
            changedNotes = changed.take(GuestLinkResult.MAX_LISTED_NOTES)
                .map { GuestLinkNote(noteId = it.noteId, title = it.noteTitle) },
        )
    }
}
