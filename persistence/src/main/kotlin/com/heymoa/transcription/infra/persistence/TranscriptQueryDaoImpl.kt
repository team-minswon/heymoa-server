package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QSegmentSpeakerAssignmentEntity.Companion.segmentSpeakerAssignmentEntity as segmentSpeakerAssignment
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

/**
 * 세션을 조인하지 않는다. 발화가 노트에 속하고 좌표도 회의 축이라 노트 안에서 곧바로 정렬된다.
 */
@Repository
class TranscriptQueryDaoImpl(private val queryFactory: JPAQueryFactory) : TranscriptQueryDao {
    private val projection = QTranscriptSegmentRow(
        transcriptSegment.id,
        transcriptSegment.transcriptionSessionId,
        transcriptSegment.sequence,
        transcriptSegment.text,
        transcriptSegment.startedAtMs,
        transcriptSegment.endedAtMs,
        transcriptSegment.speakerLabel,
        segmentSpeakerAssignment.participantId,
    )

    override fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        // `leftJoin` 이다. 개별 지정은 대부분의 발화에 없다 — inner 로 조이면 전사가
        // 사람이 손댄 몇 줄로 줄어든다.
        .leftJoin(segmentSpeakerAssignment)
        .on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
        .where(transcriptSegment.noteId.eq(noteId))
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .fetch()
        .map { it.toProjection() }

    override fun findAfter(
        noteId: String,
        afterStartedAtMs: Long,
        afterSequence: Long,
        limit: Long?,
    ): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        .leftJoin(segmentSpeakerAssignment)
        .on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
        .where(
            transcriptSegment.noteId.eq(noteId),
            // OR 필터 대신 정렬 축 전체를 범위로 비교해 커서 앞의 발화를 다시 읽지 않습니다.
            // 같은 ms의 뒤 순번도 포함하며 PostgreSQL 복합 인덱스의 시작점으로 내려갑니다.
            Expressions.booleanTemplate(
                "({0}, {1}) > ({2}, {3})",
                transcriptSegment.startedAtMs,
                transcriptSegment.sequence,
                afterStartedAtMs,
                afterSequence,
            ),
        )
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .apply { if (limit != null) limit(limit) }
        .fetch()
        .map { it.toProjection() }

    override fun findSegmentIdsByNoteId(noteId: String): List<String> = queryFactory
        .select(transcriptSegment.id)
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId))
        .fetch()
}
