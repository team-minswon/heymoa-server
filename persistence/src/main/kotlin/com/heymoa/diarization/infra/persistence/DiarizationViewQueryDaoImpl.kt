package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.application.dto.DiarizationJobStatusProjection
import com.heymoa.diarization.application.dto.QDiarizationJobStatusProjection
import com.heymoa.diarization.application.dto.QSpeakerSegmentProjection
import com.heymoa.diarization.application.dto.QSpeakerTurnProjection
import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.application.dto.SpeakerTurnProjection
import com.heymoa.diarization.domain.QDiarizationJob.Companion.diarizationJob
import com.heymoa.diarization.domain.QDiarizationTurn.Companion.diarizationTurn
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class DiarizationViewQueryDaoImpl(private val query: JPAQueryFactory) : DiarizationViewQueryDao {
    override fun labeledSegments(noteId: String): List<SpeakerSegmentProjection> = query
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

    override fun jobStatus(noteId: String): DiarizationJobStatusProjection? = query
        .select(QDiarizationJobStatusProjection(diarizationJob.id, diarizationJob.stage, diarizationJob.outcome))
        .from(diarizationJob)
        .where(diarizationJob.noteId.eq(noteId))
        .fetchOne()

    override fun turns(diarizationJobId: String): List<SpeakerTurnProjection> = query
        .select(
            QSpeakerTurnProjection(
                diarizationTurn.speakerLabel,
                diarizationTurn.startedAtMs,
                diarizationTurn.endedAtMs,
            ),
        )
        .from(diarizationTurn)
        .where(diarizationTurn.diarizationJobId.eq(diarizationJobId))
        .fetch()
}
