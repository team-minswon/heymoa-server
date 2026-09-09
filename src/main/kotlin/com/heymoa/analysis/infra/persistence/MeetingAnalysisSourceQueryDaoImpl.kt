package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisSourceQueryDao
import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.QDiarizationJob.Companion.diarizationJob
import com.heymoa.diarization.domain.QSegmentSpeakerAssignment.Companion.segmentSpeakerAssignment
import com.heymoa.diarization.domain.QSpeakerAssignment.Companion.speakerAssignment
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.domain.QTranscriptAnalysisRun.Companion.transcriptAnalysisRun
import com.heymoa.transcription.application.TranscriptQueryDao
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

@Repository
class MeetingAnalysisSourceQueryDaoImpl(
    private val query: JPAQueryFactory,
    private val transcriptDao: TranscriptQueryDao,
    private val proposalViewer: ProposalViewerQueryDao,
    private val proposalDao: ProposalQueryDao,
    private val participants: NoteParticipantHandler,
) : MeetingAnalysisSourceQueryDao {
    override fun findByNoteId(noteId: String): MeetingAnalysisSource.Contents {
        val utterances = transcriptDao.findAllByNoteId(noteId).sortedBy { it.sequence }
        val byId = utterances.associateBy { it.segmentId }
        val job = query.selectFrom(diarizationJob).where(diarizationJob.noteId.eq(noteId)).fetchOne()
        val targets = job?.mappingResult?.takeIf { result ->
            job.outcome == DiarizationOutcome.SUCCEEDED &&
                result.map { it.segmentId }.distinct().size == result.size &&
                result.all { it.segmentId in byId && byId.getValue(it.segmentId).speakerLabel == it.speakerLabel }
        }?.map { it.segmentId }
        val runs = query.selectFrom(transcriptAnalysisRun)
            .where(transcriptAnalysisRun.noteId.eq(noteId))
            .orderBy(transcriptAnalysisRun.completionOrder.asc().nullsFirst(), transcriptAnalysisRun.id.asc())
            .fetch()
            .map { run ->
                MeetingAnalysisSource.Run(
                    run.id,
                    run.startSequence,
                    run.endSequence,
                    run.status(proposalDao.findChangeIdsByRunId(run.id).size),
                    run.completionOrder,
                    run.completedAt,
                    run.rejectionReason,
                    run.dropReasons.toList(),
                )
            }
        val labels = query.selectFrom(speakerAssignment).where(speakerAssignment.noteId.eq(noteId))
            .orderBy(speakerAssignment.speakerLabel.asc()).fetch()
            .map { MeetingAnalysisSource.LabelAssignment(it.speakerLabel, it.participantId, it.editedByUserId) }
        val overrides = query.selectFrom(segmentSpeakerAssignment).where(segmentSpeakerAssignment.noteId.eq(noteId))
            .orderBy(segmentSpeakerAssignment.segmentId.asc()).fetch()
            .map { MeetingAnalysisSource.SegmentAssignment(it.segmentId, it.participantId, it.editedByUserId) }
        return MeetingAnalysisSource.Contents(
            utterances,
            proposalViewer.findAllByNoteId(noteId).proposals,
            runs,
            job?.let {
                MeetingAnalysisSource.Diarization(requireNotNull(it.id), it.stage, it.outcome, targets)
            },
            labels,
            overrides,
            participants.resolve(noteId).map { MeetingAnalysisSource.Participant(it.participantId, it.name) },
        )
    }
}
