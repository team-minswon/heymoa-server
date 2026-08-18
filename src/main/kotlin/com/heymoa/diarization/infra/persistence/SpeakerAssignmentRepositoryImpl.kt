package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.application.dto.AssignedSpeakerProjection
import com.heymoa.diarization.application.dto.QAssignedSpeakerProjection
import com.heymoa.diarization.domain.QSpeakerAssignment.Companion.speakerAssignment
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.domain.QNoteParticipant.Companion.noteParticipant
import com.heymoa.user.domain.QUser.Companion.user
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

interface SpeakerAssignmentJpaRepository : JpaRepository<SpeakerAssignment, String> {
    fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment?

    fun findByNoteIdAndParticipantId(noteId: String, participantId: String): SpeakerAssignment?
}

@Repository
class SpeakerAssignmentRepositoryImpl(
    private val jpa: SpeakerAssignmentJpaRepository,
    private val queryFactory: JPAQueryFactory,
) : SpeakerAssignmentRepository {
    override fun save(assignment: SpeakerAssignment): SpeakerAssignment = jpa.save(assignment)

    override fun findByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): SpeakerAssignment? =
        jpa.findByNoteIdAndSpeakerLabel(noteId, speakerLabel)

    override fun findByNoteIdAndParticipantId(noteId: String, participantId: String): SpeakerAssignment? =
        jpa.findByNoteIdAndParticipantId(noteId, participantId)

    /**
     * **`leftJoin` 이다.** 「참석자 중에 없다」로 확정한 행은 `participant_id` 가 `null` 인데,
     * inner 로 조이면 그 행이 사라져 **「아직 안 봤다」와 구분이 안 된다.**
     */
    override fun findAssignedByNoteId(noteId: String): List<AssignedSpeakerProjection> = queryFactory
        .select(QAssignedSpeakerProjection(speakerAssignment.speakerLabel, user.id, user.name))
        .from(speakerAssignment)
        .leftJoin(noteParticipant).on(noteParticipant.id.eq(speakerAssignment.participantId))
        .leftJoin(user).on(user.id.eq(noteParticipant.userId))
        .where(speakerAssignment.noteId.eq(noteId))
        .fetch()
}
