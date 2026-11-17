package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.heymoa.workspace.application.dto.GuestLinkResult
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class LinkWorkspaceGuestService(
    private val linkHandler: WorkspaceGuestLinkHandler,
    private val notePort: GuestLinkNotePort,
    private val speakerPort: GuestLinkSpeakerPort,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(
        workspaceId: String,
        actorUserId: String,
        guestId: String,
        targetUserId: String,
    ): GuestLinkResult {
        val plan = linkHandler.plan(workspaceId, actorUserId, guestId, targetUserId, lockGuest = true)

        val (toDelete, toRelink) = plan.changed.partition(::keepsAccountRecord)

        // 벌크 UPDATE 라 이 줄에서 곧바로 DB 에 나가므로 아래 삭제와 순서가 뒤집히지 않습니다.
        val movedSpeakers = toRelink.sumOf(::repointSpeakers)

        // 사이에 flush 가 없으면 Hibernate 가 UPDATE 를 먼저 내보내 uk_note_participants_note_user 에 걸립니다.
        val deletedIds = toDelete.map { it.guestParticipantId } +
            toRelink.mapNotNull { it.accountParticipantId }
        if (deletedIds.isNotEmpty()) {
            notePort.deleteParticipants(deletedIds)
        }

        notePort.linkParticipantsToAccount(toRelink.map { it.guestParticipantId }, targetUserId)

        workspaceGuestRepository.delete(plan.guest)

        log.info(
            "임시 참여자 연동 완료: workspaceId={}, userId={}, guestId={}, targetUserId={}, " +
                "changedNoteIds={}, movedSpeakers={}",
            workspaceId,
            actorUserId,
            guestId,
            targetUserId,
            plan.changed.map { it.noteId },
            movedSpeakers,
        )
        return plan.toResult()
    }

    private fun keepsAccountRecord(plan: GuestLinkPlanProjection): Boolean =
        plan.accountParticipantId != null && !plan.guestHasSpeaker

    private fun repointSpeakers(plan: GuestLinkPlanProjection): Long {
        val accountParticipantId = plan.accountParticipantId ?: return 0
        return speakerPort.repointSpeakers(accountParticipantId, plan.guestParticipantId)
    }
}
