package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.GuestLinkNote
import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.heymoa.workspace.application.dto.GuestLinkResult
import com.heymoa.workspace.application.exception.ConcurrentGuestLinkException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceGuest
import org.springframework.stereotype.Component

@Component
class WorkspaceGuestLinkHandler(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val workspaceGuestLinkQueryDao: WorkspaceGuestLinkQueryDao,
    private val notePort: GuestLinkNotePort,
) {
    fun plan(
        workspaceId: String,
        actorUserId: String,
        guestId: String,
        targetUserId: String,
        /** 실행만 `true` 입니다. 미리보기는 `readOnly` 트랜잭션이라 잠글 수 없습니다(Postgres 가 `SELECT ... FOR NO KEY UPDATE` 를 거절합니다). */
        lockGuest: Boolean = false,
    ): GuestLinkPlan {
        workspaceAccessHandler.requireAdmin(workspaceId, actorUserId)

        val guest = workspaceGuestRepository.findById(guestId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, targetUserId)
            ?: throw WorkspaceMemberNotFoundException("워크스페이스 멤버가 아닙니다: userId=$targetUserId")

        val changed = workspaceGuestLinkQueryDao.findLinkPlan(guestId, targetUserId)
        if (!lockGuest) {
            return GuestLinkPlan(guest = guest, targetUserId = targetUserId, changed = changed)
        }

        notePort.lockNotes(changed.map { it.noteId }.toSet())

        workspaceGuestRepository.findByIdForUpdate(guestId)
            ?: throw WorkspaceGuestNotFoundException("임시 참여자를 찾을 수 없습니다: guestId=$guestId")

        val locked = workspaceGuestLinkQueryDao.findLinkPlan(guestId, targetUserId)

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
