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
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 가 채워진 모델이다. */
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

    /**
     * **전부 `leftJoin` 이다.** 「참석자 중에 없다」로 확정한 행은 `participant_id` 가 `null` 인데,
     * inner 로 조이면 그 행이 사라져 **「아직 안 봤다」와 구분이 안 된다.**
     *
     * 임시 참여자 조인이 하나 더 붙었다 (APP-491). **이걸 빼면 임시 참여자가 붙은 화자도
     * 이름이 `null` 로 나와** 「이름 안 붙임」과 화면에서 섞인다 — 사람이 이미 답한 화자가
     * 다시 「아직 안 봤다」로 세어지는 셈이다.
     */
    override fun findAssignedByNoteId(noteId: String, labels: Set<String>?): List<AssignedSpeakerProjection> {
        // 계정은 이 워크스페이스에서 보이는 이름(표시 이름 → 계정 이름), 아니면 임시 참여자 이름이다(APP-1204)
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
