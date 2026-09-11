package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.ProposalViewerQueryDao
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.ProposalRevisionProjection
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class MeetingReviewSuggestionHandlerIT(
    private val suggestions: MeetingReviewSuggestionHandler,
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val ledger: ProposalViewerQueryDao,
) : AbstractIntegrationTest() {
    @Test
    fun `검토 항목마다 끝내자는 제안 관계와 그 명제의 할 일 변경 제안만 모읍니다`() {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeetingBy(f.userId, Instant.now())
        notes.save(f.note)
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        val segment = TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "발언", 0, 1_000)
        val segmentId = requireNotNull(segments.save(segment).id)
        val deltas = listOf(
            ProposalKind.DECISION to "새 결정",
            ProposalKind.ACTION_ITEM to "끝낸 업무",
        ).map { (kind, content) ->
            val citation = Citation(segmentId, CitationRole.SUPPORTS, "{}")
            ProposalDelta(CreateOperation, null, kind, content, emptyList(), listOf(citation), "{}", "{}")
        }
        apply(ApplyTranscriptAnalysisRunCommand(f.noteId, TSID.Factory.getTsid().toString(), 1, 1, deltas, emptyList()))
        val originals = ledger.findAllByNoteId(f.noteId).proposals.associateBy { it.content }
        val decision = originals.getValue("새 결정")
        val action = originals.getValue("끝낸 업무")
        val replaced = TSID.Factory.getTsid().toString()
        val coexisting = TSID.Factory.getTsid().toString()
        val task = TSID.Factory.getTsid().toString()
        fixtures.meetingAnalysis(
            f.note,
            f.userId,
            relationsResult = """{"contexts":[],"relations":[],"projectRelations":[""" +
                relation(decision, replaced, true, segmentId) + "," + relation(decision, coexisting, false, segmentId) +
                """],"taskChanges":[${taskChange(action, task, segmentId)}]}""",
        )
        val items = fixtures.meetingReview(f.noteId).items.associateBy { it.content }

        val result = suggestions.suggestions(f.noteId, items.values.toList())

        val forDecision = requireNotNull(result[items.getValue("새 결정").itemId])
        assertThat(forDecision.replacements.map { it.target.itemId }).containsExactly(replaced)
        assertThat(forDecision.taskChanges).isEmpty()
        val change = requireNotNull(result[items.getValue("끝낸 업무").itemId]).taskChanges.single()
        assertThat(change.target.itemId).isEqualTo(task)
        assertThat(change.status).isEqualTo(KnowledgeTaskStatus.COMPLETED)
        assertThat(change.assignee).isNull()
    }

    private fun reference(proposal: ProposalRevisionProjection) =
        """{"proposalId":"${proposal.proposalId}","revision":${proposal.revision}}"""

    private fun relation(source: ProposalRevisionProjection, target: String, endsTarget: Boolean, segmentId: String) =
        """{"source":${reference(source)},"target":{"type":"APPROVED","itemId":"$target","revision":1},""" +
            """"kind":"REPLACES","label":"대체","definitionVersion":1,"judgment":"PROPOSED","endsTarget":$endsTarget,""" +
            """"reason":"회의에서 바꿈","conditions":null,"citations":["$segmentId"],"approvedEvidence":[]}"""

    private fun taskChange(proposal: ProposalRevisionProjection, target: String, segmentId: String) =
        """{"proposal":${reference(proposal)},"target":{"type":"APPROVED","itemId":"$target","revision":1},""" +
            """"status":"COMPLETED","reason":"끝났다고 말함","citations":["$segmentId"]}"""
}
