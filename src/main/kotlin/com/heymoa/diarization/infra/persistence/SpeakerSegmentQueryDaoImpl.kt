package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.SpeakerSegmentQueryDao
import com.heymoa.diarization.application.dto.QSpeakerSegmentProjection
import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.transcription.domain.QTranscriptSegment.Companion.transcriptSegment
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class SpeakerSegmentQueryDaoImpl(private val query: JPAQueryFactory) : SpeakerSegmentQueryDao {
    override fun labeledByNoteId(noteId: String): List<SpeakerSegmentProjection> = query
        .select(
            QSpeakerSegmentProjection(
                transcriptSegment.id,
                transcriptSegment.speakerLabel,
                transcriptSegment.startedAtMs,
                transcriptSegment.endedAtMs,
            ),
        )
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.speakerLabel.isNotNull)
        .fetch()
}
