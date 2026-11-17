package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.infra.persistence.QNoteEntity.Companion.noteEntity
import com.heymoa.note.infra.persistence.QNoteParticipantEntity.Companion.noteParticipantEntity
import com.heymoa.workspace.infra.persistence.MemberNameExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QSpeakerAssignmentEntity.Companion.speakerAssignmentEntity as speakerAssignment
import com.heymoa.project.infra.persistence.QProjectEntity.Companion.projectEntity as project
import com.heymoa.user.infra.persistence.QUserEntity.Companion.userEntity as user
import com.heymoa.workspace.infra.persistence.QWorkspaceGuestEntity.Companion.workspaceGuestEntity as workspaceGuest
import com.heymoa.workspace.infra.persistence.QWorkspaceMemberEntity.Companion.workspaceMemberEntity as workspaceMember

interface SpeakerAssignmentJpaRepository : JpaRepository<SpeakerAssignmentEntity, String> {
    fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignmentEntity?
}

@Repository
class SpeakerAssignmentRepositoryImpl(
    private val jpa: SpeakerAssignmentJpaRepository,
    private val queryFactory: JPAQueryFactory,
) : SpeakerAssignmentRepository {
    override fun save(assignment: SpeakerAssignment): SpeakerAssignment {
        val entity = assignment.id
            ?.let { id -> requireNotNull(jpa.findByIdOrNull(id)) { "화자 지정이 없습니다: id=$id" } }
            ?.also { it.reflect(assignment) }
            ?: SpeakerAssignmentEntity.from(assignment)
        return jpa.save(entity).toDomain()
    }

    override fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment? =
        jpa.findByNoteIdAndSpeakerLabel(noteId, speakerLabel)?.toDomain()

    override fun repointParticipant(fromParticipantId: String, toParticipantId: String): Long = queryFactory
        .update(speakerAssignment)
        .set(speakerAssignment.participantId, toParticipantId)
        .where(speakerAssignment.participantId.eq(fromParticipantId))
        .execute()

    override fun findAssignedByNoteId(noteId: String, labels: Set<String>?): List<AssignedSpeakerProjection> {
        val assignedName = MemberNameExpressions.orGuest(workspaceMember, user.name, workspaceGuest.displayName)
        return queryFactory
            .select(
                QAssignedSpeakerRow(
                    speakerAssignment.speakerLabel,
                    speakerAssignment.participantId,
                    assignedName,
                ),
            )
            .from(speakerAssignment)
            .leftJoin(noteParticipantEntity).on(noteParticipantEntity.id.eq(speakerAssignment.participantId))
            .leftJoin(user).on(user.id.eq(noteParticipantEntity.userId))
            .leftJoin(workspaceGuest).on(workspaceGuest.id.eq(noteParticipantEntity.guestId))
            .leftJoin(noteEntity).on(noteEntity.id.eq(speakerAssignment.noteId))
            .leftJoin(project).on(project.id.eq(noteEntity.projectId))
            .leftJoin(workspaceMember)
            .on(workspaceMember.userId.eq(user.id).and(workspaceMember.workspaceId.eq(project.workspaceId)))
            .where(speakerAssignment.noteId.eq(noteId), labels?.let { speakerAssignment.speakerLabel.`in`(it) })
            .fetch()
            .map { it.toProjection() }
    }
}
