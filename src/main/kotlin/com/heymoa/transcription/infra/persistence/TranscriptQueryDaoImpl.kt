package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.dto.QTranscriptSegmentProjection
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

/**
 * **세션 조인이 사라졌다** (APP-414). 발화의 소속이 세션 → 노트로 옮겨졌고 좌표도 회의 축이라,
 * 노트 안에서 곧바로 정렬된다. 예전에는 세션을 조인해 `startedAt` 으로 세우고 그 안에서
 * 세션 내 순서를 봐야 했다.
 */
@Repository
class TranscriptQueryDaoImpl(private val queryFactory: JPAQueryFactory) : TranscriptQueryDao {
    private val projection = QTranscriptSegmentProjection(
        transcriptSegment.id,
        transcriptSegment.transcriptionSessionId,
        transcriptSegment.sequence,
        transcriptSegment.text,
        transcriptSegment.startedAtMs,
        transcriptSegment.endedAtMs,
        transcriptSegment.speakerLabel,
    )

    override fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId))
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .fetch()

    override fun findSegmentIdsByNoteId(noteId: String): List<String> = queryFactory
        .select(transcriptSegment.id)
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId))
        .fetch()
}
