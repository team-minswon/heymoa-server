package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.application.dto.QAssignedSpeakerProjection
import com.heymoa.diarization.domain.QSpeakerAssignment.Companion.speakerAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceGuestEntity.Companion.workspaceGuestEntity as workspaceGuest

interface SpeakerAssignmentJpaRepository : JpaRepository<SpeakerAssignment, String> {
    fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment?
}

@Repository
class SpeakerAssignmentRepositoryImpl(
    private val jpa: SpeakerAssignmentJpaRepository,
    private val queryFactory: JPAQueryFactory,
) : SpeakerAssignmentRepository {
    override fun save(assignment: SpeakerAssignment): SpeakerAssignment = jpa.save(assignment)

    override fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment? =
        jpa.findByNoteIdAndSpeakerLabel(noteId, speakerLabel)

    override fun repointParticipant(fromParticipantId: String, toParticipantId: String): Long = queryFactory
        .update(speakerAssignment)
        .set(speakerAssignment.participantId, toParticipantId)
        .where(speakerAssignment.participantId.eq(fromParticipantId))
        .execute()

    /**
     * **전부 `leftJoin` 이다.** 「참석자 중에 없다」로 확정한 행은 `participant_id` 가 `null` 인데,
     * inner 로 조이면 그 행이 사라져 **「아직 안 봤다」와 구분이 안 된다.**
     *
     * 임시 참여자 조인이 하나 더 붙었다 (APP-491). **이걸 빼면 임시 참여자가 붙은 화자도
     * 이름이 `null` 로 나와** 「이름 안 붙임」과 화면에서 섞인다 — 사람이 이미 답한 화자가
     * 다시 「아직 안 봤다」로 세어지는 셈이다.
     */
    override fun findAssignedByNoteId(noteId: String): List<AssignedSpeakerProjection> {
        val assignedName = Expressions.stringTemplate("coalesce({0}, {1})", user.name, workspaceGuest.displayName)
        return queryFactory
            .select(
                QAssignedSpeakerProjection(
                    speakerAssignment.speakerLabel,
                    speakerAssignment.participantId,
                    assignedName,
                ),
            )
            .from(speakerAssignment)
            .leftJoin(noteParticipantEntity).on(noteParticipantEntity.id.eq(speakerAssignment.participantId))
            .leftJoin(user).on(user.id.eq(noteParticipantEntity.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipantEntity.guestId))
            .where(speakerAssignment.noteId.eq(noteId))
            .fetch()
    }
}
