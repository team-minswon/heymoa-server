package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.SegmentSpeakerAssignmentRepository
import com.heymoa.diarization.domain.SegmentSpeakerAssignment
import com.querydsl.jpa.JPAExpressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QSegmentSpeakerAssignmentEntity.Companion.segmentSpeakerAssignmentEntity as segmentSpeakerAssignment
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

interface SegmentSpeakerAssignmentJpaRepository : JpaRepository<SegmentSpeakerAssignmentEntity, String> {
    fun findBySegmentId(segmentId: String): SegmentSpeakerAssignmentEntity?
}

@Repository
class SegmentSpeakerAssignmentRepositoryImpl(
    private val jpa: SegmentSpeakerAssignmentJpaRepository,
    private val queryFactory: JPAQueryFactory,
) : SegmentSpeakerAssignmentRepository {
    override fun save(assignment: SegmentSpeakerAssignment): SegmentSpeakerAssignment {
        val entity = assignment.id
            ?.let { id -> requireNotNull(jpa.findByIdOrNull(id)) { "발화 화자 지정이 없습니다: id=$id" } }
            ?.also { it.reflect(assignment) }
            ?: SegmentSpeakerAssignmentEntity.from(assignment)
        return jpa.save(entity).toDomain()
    }

    override fun findBySegmentId(segmentId: String): SegmentSpeakerAssignment? =
        jpa.findBySegmentId(segmentId)?.toDomain()

    override fun delete(assignment: SegmentSpeakerAssignment) = jpa.deleteById(requireNotNull(assignment.id))

    override fun repointParticipant(fromParticipantId: String, toParticipantId: String): Long = queryFactory
        .update(segmentSpeakerAssignment)
        .set(segmentSpeakerAssignment.participantId, toParticipantId)
        .where(segmentSpeakerAssignment.participantId.eq(fromParticipantId))
        .execute()

    // 벌크 삭제라 영속성 컨텍스트를 지나지 않습니다. 부르는 쪽은 이 엔티티를 들고 있지 않습니다.
    override fun deleteByNoteIdAndSpeakerLabel(noteId: String, speakerLabel: String): Long = queryFactory
        .delete(segmentSpeakerAssignment)
        .where(
            segmentSpeakerAssignment.noteId.eq(noteId),
            segmentSpeakerAssignment.segmentId.`in`(
                JPAExpressions.select(transcriptSegment.id)
                    .from(transcriptSegment)
                    .where(
                        transcriptSegment.noteId.eq(noteId),
                        transcriptSegment.speakerLabel.eq(speakerLabel),
                    ),
            ),
        )
        .execute()
}
