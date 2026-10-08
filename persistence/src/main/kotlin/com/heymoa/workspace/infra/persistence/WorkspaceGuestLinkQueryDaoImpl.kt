package com.heymoa.workspace.infra.persistence

import com.heymoa.diarization.infra.persistence.QSegmentSpeakerAssignmentEntity
import com.heymoa.diarization.infra.persistence.QSpeakerAssignmentEntity
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.note.infra.persistence.QNoteParticipantEntity
import com.heymoa.workspace.application.WorkspaceGuestLinkQueryDao
import com.heymoa.workspace.application.dto.GuestLinkPlanProjection
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class WorkspaceGuestLinkQueryDaoImpl(private val queryFactory: JPAQueryFactory) : WorkspaceGuestLinkQueryDao {
    /**
     * 임시 참여자의 참여 기록에서 시작해 **회의마다 한 행**을 읽는다. 참여 기록을 같은 표에서
     * 두 번 보므로 별칭이 둘이다.
     *
     * 계정 참여 기록은 `leftJoin` 이다 — 계정이 아직 참여자가 아닌 회의도 정상이고, inner 로
     * 조이면 그 회의들이 **판정에서 통째로 사라진다.**
     *
     * **화자는 조인이 아니라 `exists` 로 본다.** V41 이 한 참여 기록에 화자 여럿을 허용해서,
     * 조인하면 화자 수만큼 회의가 불어난다 — 「바뀐 회의 수」가 부풀고 같은 회의를 두 번
     * 처리하게 된다. 쓰는 쪽은 어차피 「붙었나」만 본다.
     */
    override fun findLinkPlan(guestId: String, targetUserId: String): List<GuestLinkPlanProjection> {
        val guestParticipant = QNoteParticipantEntity("guestParticipant")
        val accountParticipant = QNoteParticipantEntity("accountParticipant")
        val guestAssignment = QSpeakerAssignmentEntity("guestAssignment")
        val guestSegmentAssignment = QSegmentSpeakerAssignmentEntity("guestSegmentAssignment")

        // **발화 단위 지정도 화자로 센다.** 라벨은 없고 그 줄만 지정한 기록을 지우면 그 지정이
        // CASCADE 로 사라진다 — 사람이 한 줄씩 콕 집어 고쳐 둔 것이 연동 한 번에 날아간다.
        val hasSpeaker = Expressions.anyOf(
            JPAExpressions.selectOne()
                .from(guestAssignment)
                .where(guestAssignment.participantId.eq(guestParticipant.id))
                .exists(),
            JPAExpressions.selectOne()
                .from(guestSegmentAssignment)
                .where(guestSegmentAssignment.participantId.eq(guestParticipant.id))
                .exists(),
        )

        return queryFactory
            .select(
                QGuestLinkPlanRow(
                    guestParticipant.noteId,
                    noteEntity.title,
                    guestParticipant.id,
                    hasSpeaker,
                    accountParticipant.id,
                ),
            )
            .from(guestParticipant)
            .join(noteEntity).on(noteEntity.id.eq(guestParticipant.noteId))
            .leftJoin(accountParticipant).on(
                accountParticipant.noteId.eq(guestParticipant.noteId)
                    .and(accountParticipant.userId.eq(targetUserId)),
            )
            .where(guestParticipant.guestId.eq(guestId))
            .orderBy(noteEntity.createdAt.desc(), guestParticipant.noteId.asc())
            .fetch()
            .map { it.toProjection() }
    }
}
