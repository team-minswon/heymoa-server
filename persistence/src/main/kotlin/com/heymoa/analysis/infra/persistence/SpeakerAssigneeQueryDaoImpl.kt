package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.SpeakerAssigneeQueryDao
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QSegmentSpeakerAssignmentEntity.Companion.segmentSpeakerAssignmentEntity as segmentSpeakerAssignment
import com.heymoa.diarization.infra.persistence.QSpeakerAssignmentEntity.Companion.speakerAssignmentEntity as speakerAssignment
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class SpeakerAssigneeQueryDaoImpl(private val query: JPAQueryFactory) : SpeakerAssigneeQueryDao {
    override fun effectiveParticipants(
        pairs: Collection<Pair<String, String>>,
    ): Map<Pair<String, String>, Set<String?>> {
        val wanted = pairs.toSet()
        if (wanted.isEmpty()) return emptyMap()
        val participantId = Expressions.stringTemplate(
            "coalesce({0}, {1})",
            segmentSpeakerAssignment.participantId,
            speakerAssignment.participantId,
        )
        return query.select(transcriptSegment.noteId, transcriptSegment.speakerLabel, participantId).distinct()
            .from(transcriptSegment)
            .leftJoin(segmentSpeakerAssignment).on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
            .leftJoin(speakerAssignment).on(
                speakerAssignment.noteId.eq(transcriptSegment.noteId),
                speakerAssignment.speakerLabel.eq(transcriptSegment.speakerLabel),
            )
            .where(
                transcriptSegment.noteId.`in`(wanted.map { it.first }.toSet()),
                transcriptSegment.speakerLabel.`in`(wanted.map { it.second }.toSet()),
            )
            .fetch()
            .map { row ->
                val pair = requireNotNull(row.get(transcriptSegment.noteId)) to
                    requireNotNull(row.get(transcriptSegment.speakerLabel))
                pair to row.get(participantId)
            }
            // 노트 IN × 라벨 IN 은 요청한 쌍의 상위집합이라 여기서 좁힌다
            .filter { (pair, _) -> pair in wanted }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }
    }

    override fun hasUtterance(noteId: String, label: String): Boolean = query.selectOne().from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.speakerLabel.eq(label))
        .fetchFirst() != null
}
