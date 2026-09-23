package com.heymoa.transcription.infra.persistence

import com.heymoa.diarization.domain.QSegmentSpeakerAssignment.Companion.segmentSpeakerAssignment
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
        segmentSpeakerAssignment.participantId,
    )

    override fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        // **`leftJoin` 이다.** 개별 지정은 대부분의 발화에 없다 — inner 로 조이면 전사가
        // 사람이 손댄 몇 줄로 줄어든다.
        .leftJoin(segmentSpeakerAssignment)
        .on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
        .where(transcriptSegment.noteId.eq(noteId))
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .fetch()

    override fun findAfter(
        noteId: String,
        afterStartedAtMs: Long,
        afterSequence: Long,
    ): List<TranscriptSegmentProjection> = queryFactory
        .select(projection)
        .from(transcriptSegment)
        .leftJoin(segmentSpeakerAssignment)
        .on(segmentSpeakerAssignment.segmentId.eq(transcriptSegment.id))
        .where(
            transcriptSegment.noteId.eq(noteId),
            // 정렬 축과 **같은 모양의** 사전식 비교다. `startedAtMs` 만 보면 같은 ms 에 들어온
            // 발화가 조용히 빠지고, `sequence` 만 보면 회의 축 순서와 어긋난다.
            transcriptSegment.startedAtMs.gt(afterStartedAtMs).or(
                transcriptSegment.startedAtMs.eq(afterStartedAtMs)
                    .and(transcriptSegment.sequence.gt(afterSequence)),
            ),
        )
        .orderBy(transcriptSegment.startedAtMs.asc(), transcriptSegment.sequence.asc())
        .fetch()

    override fun findSegmentIdsByNoteId(noteId: String): List<String> = queryFactory
        .select(transcriptSegment.id)
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId))
        .fetch()
}
