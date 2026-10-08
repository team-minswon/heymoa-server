package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationViewQueryDao
import com.heymoa.diarization.application.dto.DiarizationJobStatusProjection
import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.application.dto.SpeakerTurnProjection
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QDiarizationJobEntity.Companion.diarizationJobEntity as diarizationJob
import com.heymoa.diarization.infra.persistence.QDiarizationTurnEntity.Companion.diarizationTurnEntity as diarizationTurn
import com.heymoa.transcription.infra.persistence.QTranscriptSegmentEntity.Companion.transcriptSegmentEntity as transcriptSegment

@Repository
class DiarizationViewQueryDaoImpl(private val query: JPAQueryFactory) : DiarizationViewQueryDao {
    override fun labeledSegments(noteId: String): List<SpeakerSegmentProjection> = query
        .select(
            QSpeakerSegmentRow(
                transcriptSegment.id,
                transcriptSegment.speakerLabel,
                transcriptSegment.startedAtMs,
                transcriptSegment.endedAtMs,
            ),
        )
        .from(transcriptSegment)
        .where(transcriptSegment.noteId.eq(noteId), transcriptSegment.speakerLabel.isNotNull)
        .fetch()
        .map { it.toProjection() }

    override fun jobStatus(noteId: String): DiarizationJobStatusProjection? = query
        .select(QDiarizationJobStatusRow(diarizationJob.id, diarizationJob.stage, diarizationJob.outcome))
        .from(diarizationJob)
        .where(diarizationJob.noteId.eq(noteId))
        .fetchOne()
        ?.toProjection()

    override fun turns(diarizationJobId: String): List<SpeakerTurnProjection> = query
        .select(
            QSpeakerTurnRow(
                diarizationTurn.speakerLabel,
                diarizationTurn.startedAtMs,
                diarizationTurn.endedAtMs,
            ),
        )
        .from(diarizationTurn)
        .where(diarizationTurn.diarizationJobId.eq(diarizationJobId))
        .fetch()
        .map { it.toProjection() }
}
