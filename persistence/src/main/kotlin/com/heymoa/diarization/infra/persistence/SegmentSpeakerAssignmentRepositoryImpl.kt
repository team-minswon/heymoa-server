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
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 가 채워진 모델이다. */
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

    /**
     * **`note_id` 를 조건에 같이 둔다.** 하위 질의만으로도 결과는 같지만, 그러면 이 노트의
     * 행만 지운다는 것이 하위 질의를 읽어야 보인다. 인덱스(`idx_..._note`)도 이쪽이 쓴다.
     *
     * 벌크 삭제라 영속성 컨텍스트를 안 지난다. 부르는 쪽(`AssignNoteSpeakerService`)이 이
     * 엔티티를 안 들고 있어 문제가 없고, 뒤이은 조회는 Querydsl 이 flush 하고 나간다.
     */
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
