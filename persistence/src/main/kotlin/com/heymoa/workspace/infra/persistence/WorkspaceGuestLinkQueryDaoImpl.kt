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
    override fun findLinkPlan(guestId: String, targetUserId: String): List<GuestLinkPlanProjection> {
        val guestParticipant = QNoteParticipantEntity("guestParticipant")
        val accountParticipant = QNoteParticipantEntity("accountParticipant")
        val guestAssignment = QSpeakerAssignmentEntity("guestAssignment")
        val guestSegmentAssignment = QSegmentSpeakerAssignmentEntity("guestSegmentAssignment")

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
