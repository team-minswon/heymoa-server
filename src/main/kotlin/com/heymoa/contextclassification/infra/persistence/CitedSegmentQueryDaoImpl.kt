package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.CitedSegmentQueryDao
import com.heymoa.contextclassification.application.dto.CitedSegmentDisplayProjection
import com.heymoa.contextclassification.application.dto.QCitedSegmentDisplayProjection
import com.heymoa.contextclassification.application.dto.QCitedSegmentProjection
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class CitedSegmentQueryDaoImpl(private val queryFactory: JPAQueryFactory) : CitedSegmentQueryDao {
    override fun findSequences(noteId: String, segmentIds: Collection<String>): Map<String, Long> {
        if (segmentIds.isEmpty()) return emptyMap()
        return queryFactory
            .select(QCitedSegmentProjection(transcriptSegment.id, transcriptSegment.sequence))
            .from(transcriptSegment)
            .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.id.`in`(segmentIds))
            .fetch()
            .associate { it.segmentId to it.sequence }
    }

    override fun countInRange(noteId: String, fromSequence: Long, toSequence: Long): Long = queryFactory
        .select(transcriptSegment.count())
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.sequence.between(fromSequence, toSequence))
        .fetchOne() ?: 0L

    override fun findDisplay(noteId: String, segmentIds: Collection<String>): List<CitedSegmentDisplayProjection> {
        if (segmentIds.isEmpty()) return emptyList()
        return queryFactory
            .select(
                QCitedSegmentDisplayProjection(
                    transcriptSegment.id,
                    transcriptSegment.sequence,
                    transcriptSegment.text,
                    transcriptSegment.startedAtMs,
                    transcriptSegment.endedAtMs,
                ),
            )
            .from(transcriptSegment)
            .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.id.`in`(segmentIds))
            .orderBy(transcriptSegment.sequence.asc(), transcriptSegment.id.asc())
            .fetch()
    }
}
