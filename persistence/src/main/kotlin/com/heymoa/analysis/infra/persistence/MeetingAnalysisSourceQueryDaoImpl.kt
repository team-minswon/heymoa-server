package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.MeetingAnalysisSourceQueryDao
import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.diarization.infra.persistence.QDiarizationSegmentMappingEmbeddable
import com.heymoa.note.application.AgendaRepository
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.transcription.application.TranscriptQueryDao
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository
import com.heymoa.diarization.infra.persistence.QDiarizationJobEntity.Companion.diarizationJobEntity as diarizationJob
import com.heymoa.diarization.infra.persistence.QSpeakerAssignmentEntity.Companion.speakerAssignmentEntity as speakerAssignment
import com.heymoa.proposal.infra.persistence.QProposalChangeEntity.Companion.proposalChangeEntity as proposalChange
import com.heymoa.proposal.infra.persistence.QTranscriptAnalysisRunEntity.Companion.transcriptAnalysisRunEntity as transcriptAnalysisRun

@Repository
class MeetingAnalysisSourceQueryDaoImpl(
    private val query: JPAQueryFactory,
    private val transcriptDao: TranscriptQueryDao,
    private val proposalViewer: ProposalViewerQueryDao,
    private val participants: NoteParticipantHandler,
    private val agendas: AgendaRepository,
) : MeetingAnalysisSourceQueryDao {
    override fun findByNoteId(noteId: String): MeetingAnalysisSource.Contents {
        val utterances = transcriptDao.findAllByNoteId(noteId).sortedBy { it.sequence }
        val byId = utterances.associateBy { it.segmentId }
        val job = query.select(diarizationJob.id, diarizationJob.outcome, diarizationJob.mappedAt)
            .from(diarizationJob).where(diarizationJob.noteId.eq(noteId)).fetchOne()
        val jobId = job?.get(diarizationJob.id)
        val mapping = QDiarizationSegmentMappingEmbeddable("mapping")
        val result = if (jobId != null && job.get(diarizationJob.mappedAt) != null) {
            query.select(mapping.segmentId, mapping.speakerLabel).from(diarizationJob)
                .join(diarizationJob.mappings, mapping).where(diarizationJob.id.eq(jobId)).fetch()
                .map {
                    DiarizationSegmentMapping(requireNotNull(it.get(mapping.segmentId)), it.get(mapping.speakerLabel))
                }
        } else {
            null
        }
        val targets = result?.takeIf {
            job?.get(diarizationJob.outcome) == DiarizationOutcome.SUCCEEDED &&
                it.map { m -> m.segmentId }.distinct().size == it.size &&
                it.all { m -> m.segmentId in byId && byId.getValue(m.segmentId).speakerLabel == m.speakerLabel }
        }?.map { it.segmentId }
        val runRows = query.selectFrom(transcriptAnalysisRun)
            .where(transcriptAnalysisRun.noteId.eq(noteId))
            .orderBy(transcriptAnalysisRun.completionOrder.asc().nullsFirst(), transcriptAnalysisRun.id.asc())
            .fetch()
            .map { it.toDomain() }
        val changeCounts = if (runRows.isEmpty()) {
            emptyMap()
        } else {
            query.select(proposalChange.runId, proposalChange.count()).from(proposalChange)
                .where(proposalChange.runId.`in`(runRows.map { it.id })).groupBy(proposalChange.runId).fetch()
                .associate {
                    requireNotNull(it.get(proposalChange.runId)) to
                        requireNotNull(it.get(proposalChange.count()))
                }
        }
        val runs = runRows
            .map { run ->
                MeetingAnalysisSource.Run(
                    run.id,
                    run.startSequence,
                    run.endSequence,
                    run.status(changeCounts[run.id]?.toInt() ?: 0),
                    run.completionOrder,
                    run.completedAt,
                )
            }
        val labels = query.selectFrom(speakerAssignment).where(speakerAssignment.noteId.eq(noteId))
            .orderBy(speakerAssignment.speakerLabel.asc()).fetch()
            .map { MeetingAnalysisSource.LabelAssignment(it.speakerLabel, it.participantId) }
        return MeetingAnalysisSource.Contents(
            utterances,
            proposalViewer.findAllByNoteId(noteId).proposals,
            runs,
            jobId?.let { MeetingAnalysisSource.Diarization(job.get(diarizationJob.outcome), targets) },
            labels,
            participants.resolve(noteId).map {
                MeetingAnalysisSource.Participant(it.participantId, it.name, it.userId, it.guestId)
            },
            // 정본 순서의 안건 전부(사람이 적은 사전 안건과 회의 중 확정이 만든 안건). 회의 뒤 확정이 agendaId 로 이어 씁니다
            agendas.findAllByNoteId(noteId).map { MeetingAnalysisSource.Agenda(requireNotNull(it.id), it.title) },
        )
    }
}
