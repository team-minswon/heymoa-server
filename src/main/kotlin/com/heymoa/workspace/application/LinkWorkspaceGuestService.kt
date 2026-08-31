package com.heymoa.workspace.application

import com.heymoa.diarization.application.SegmentSpeakerAssignmentRepository
import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.heymoa.workspace.application.dto.GuestLinkResult
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 임시 참여자를 계정과 잇는다 (APP-492). **되돌릴 수 없다.**
 *
 * 요점은 하나다 — **참여 기록의 `id` 를 유지한다.** `speaker_assignments.participant_id` 가
 * 그 값을 가리키므로, 지우고 새로 만들면 그 사람이 나온 모든 회의의 화자 연결이 CASCADE 로
 * 사라진다. 주인만 바꾸면 붙어 있던 화자가 그대로 산다.
 *
 * **화자가 붙은 쪽을 남기고 반대쪽을 지운다.** 화자를 옮기고 기록을 지우는 순서로 짜면
 * UPDATE 와 DELETE 의 순서에 정답이 걸리고, 뒤집히면 방금 옮긴 화자가 조용히 사라진다.
 * 옮길 일 자체를 없애는 편이 안전하다.
 *
 * **다만 양쪽에 화자가 붙어 있으면 옮기는 수밖에 없다** (V41). 그때는 사라지는 쪽에도 화자가
 * 있어서, 남기는 것만으로는 한쪽이 CASCADE 로 지워진다. 예전에는 이 경우를 아예 건너뛰었는데
 * — 합치면 한 사람이 두 화자가 되고 유니크가 그것을 막았다 — V41 이 그 유니크를 떼면서
 * 건너뛸 이유가 사라졌다. 그래서 이 한 경우만 [repointSpeakers] 로 옮기고, **지우기보다
 * 먼저 옮긴다는 것을 코드 순서와 `flush` 로 못 박는다.**
 */
@Service
class LinkWorkspaceGuestService(
    private val linkHandler: WorkspaceGuestLinkHandler,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val speakerAssignmentRepository: SpeakerAssignmentRepository,
    private val segmentSpeakerAssignmentRepository: SegmentSpeakerAssignmentRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 한 트랜잭션이다. 도중에 실패하면 부분 적용이 안 남는다. */
    @Transactional
    operator fun invoke(
        workspaceId: String,
        actorUserId: String,
        guestId: String,
        targetUserId: String,
    ): GuestLinkResult {
        // **실행은 잠그고 읽는다.** 미리보기와 달리 마지막에 이 사람을 지우므로, 계획을
        // 세운 뒤 지우기 전까지 다른 요청이 그를 새 회의에 넣지 못하게 막아야 한다.
        val plan = linkHandler.plan(workspaceId, actorUserId, guestId, targetUserId, lockGuest = true)

        val (toDelete, toRelink) = plan.changed.partition(::keepsAccountRecord)

        // **지우기보다 먼저 옮긴다.** 사라질 계정 기록에도 화자가 붙어 있으면, 그대로 지우면
        // `ON DELETE CASCADE` 가 그 화자를 조용히 가져간다. 벌크 UPDATE 라 이 줄에서 곧바로
        // DB 에 나가므로 아래 삭제와 순서가 뒤집힐 수 없다.
        val movedSpeakers = toRelink.sumOf(::repointSpeakers)

        // **지우는 것을 먼저, 한 번에.** 같은 회의에서 한 행을 지우고 다른 행의 주인을 그
        // 계정으로 바꾸므로, 사이에 flush 가 없으면 Hibernate 가 UPDATE 를 먼저 내보내
        // uk_note_participants_note_user 에 걸린다.
        val deletedIds = toDelete.map { it.guestParticipantId } +
            toRelink.mapNotNull { it.accountParticipantId }
        if (deletedIds.isNotEmpty()) {
            noteParticipantRepository.deleteAllByIdIn(deletedIds)
            noteParticipantRepository.flush()
        }

        noteParticipantRepository
            .findAllByIdIn(toRelink.map { it.guestParticipantId })
            .forEach { it.linkToAccount(targetUserId) }

        // **모든 회의가 합쳐졌으므로 임시 참여자를 남길 이유가 없다** (V41). APP-492 는
        // 건너뛴 회의가 있으면 그 참여 기록이 살아야 해서 임시 참여자도 남겼는데, 건너뛰기가
        // 사라지면서 그 경우 자체가 없어졌다.
        workspaceGuestRepository.delete(plan.guest)

        // **개수가 아니라 어느 회의였는지를 남긴다.** 잘못 이었을 때 복구의 유일한 근거다 —
        // 되돌리기가 없어서 사람이 그 회의들을 열어 화자를 다시 지정하는 수밖에 없다.
        log.info(
            "임시 참여자 연동 완료: workspaceId={}, actorUserId={}, guestId={}, targetUserId={}, " +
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

    /**
     * 계정 참여 기록을 남기고 임시 기록을 지우는 회의인가.
     *
     * 계정 기록이 이미 있고 **임시 기록에 화자가 안 붙어 있으면** 임시 쪽을 지우면 그만이다.
     * 임시 기록에 화자가 붙어 있으면 반대다 — 그쪽을 남겨야 화자가 살고, 계정 기록을 지운다.
     */
    private fun keepsAccountRecord(plan: GuestLinkPlanProjection): Boolean =
        plan.accountParticipantId != null && !plan.guestHasSpeaker

    /**
     * 사라질 계정 기록에 붙어 있던 화자를 살아남을 임시 기록으로 옮긴다.
     *
     * 이 회의에서만 일어나는 일이지만 **참여 기록 id 로 옮기므로 회의를 따로 안 좁혀도 된다** —
     * 참여 기록은 회의 하나에만 속한다.
     *
     * 라벨 지정과 발화 단위 지정을 **둘 다** 옮긴다. 발화 쪽을 빠뜨리면 사람이 한 줄씩 콕 집어
     * 고쳐 둔 것이 연동 한 번에 사라진다.
     */
    private fun repointSpeakers(plan: GuestLinkPlanProjection): Long {
        val accountParticipantId = plan.accountParticipantId ?: return 0
        return speakerAssignmentRepository
            .repointParticipant(accountParticipantId, plan.guestParticipantId) +
            segmentSpeakerAssignmentRepository
                .repointParticipant(accountParticipantId, plan.guestParticipantId)
    }
}
