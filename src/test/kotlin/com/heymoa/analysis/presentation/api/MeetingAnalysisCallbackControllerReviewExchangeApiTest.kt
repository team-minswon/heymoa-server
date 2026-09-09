package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.CaptureMeetingAnalysisRequestService
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.ReadMeetingAnalysisSourceService
import com.heymoa.analysis.application.RecordMeetingAnalysisResponseHandler
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class MeetingAnalysisCallbackControllerReviewExchangeApiTest(
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
    private val proposals: ProposalRepository,
    private val runs: TranscriptAnalysisRunRepository,
    private val requests: MeetingAnalysisRequestRepository,
    private val sourceReader: ReadMeetingAnalysisSourceService,
    private val capture: CaptureMeetingAnalysisRequestService,
    private val record: RecordMeetingAnalysisResponseHandler,
    private val responseReader: com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader,
    private val mapper: ObjectMapper,
    private val transactions: org.springframework.transaction.PlatformTransactionManager,
) : AbstractApiTest() {
    @Test
    fun `실제 AI 검토본 callback 저장 뒤 평가 재시도를 순서대로 발급합니다`() {
        val initialBody = resource("review-meeting.request.json")
        val sourceBody = resource("review-meeting.source.json")
        val initial = mapper.readTree(initialBody)
        val source = mapper.readTree(sourceBody)
        val noteId = source["noteId"].textValue()
        val projectId = source["projectId"].textValue()
        val review = initial["inputs"]["reviewSnapshot"]
        val member = fixtures.memberWithNote()
        // 교환한 식별자·좌표·종결 시각을 대조하려고 저장 당시의 합성 사실을 복원합니다.
        jdbc.update(
            "INSERT INTO projects(id, workspace_id, name, created_at, updated_at) VALUES (?, ?, ?, now(), now())",
            projectId,
            member.workspaceId,
            "검토본 교환 프로젝트",
        )
        jdbc.update(
            "INSERT INTO notes(id, project_id, title, meeting_status, meeting_started_by_user_id, meeting_ended_at, " +
                "audio_retained, created_at, updated_at) VALUES (?, ?, ?, 'ENDED', ?, ?::timestamptz, false, now(), now())",
            noteId,
            projectId,
            "검토본 교환 회의",
            member.userId,
            source["meetingEndedAt"].textValue(),
        )
        val facts = source["contents"]
        facts["utterances"].forEach { segment ->
            jdbc.update(
                "INSERT INTO transcription_sessions(id, note_id, status, ready_expires_at, created_at, updated_at) " +
                    "VALUES (?, ?, 'READY', now(), now(), now())",
                segment["transcriptionSessionId"].textValue(),
                noteId,
            )
            jdbc.update(
                "INSERT INTO transcript_segments(id, transcription_session_id, note_id, sequence, text, " +
                    "started_at_ms, ended_at_ms, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())",
                segment["segmentId"].textValue(),
                segment["transcriptionSessionId"].textValue(),
                noteId,
                segment["sequence"].longValue(),
                segment["text"].textValue(),
                segment["startedAtMs"].longValue(),
                segment["endedAtMs"].longValue(),
            )
        }
        val run = facts["runs"].single()
        org.springframework.transaction.support.TransactionTemplate(transactions).executeWithoutResult {
            runs.saveIfAbsent(
                TranscriptAnalysisRun.start(
                    run["runId"].textValue(),
                    noteId,
                    1,
                    1,
                    emptyList(),
                ),
            )
            jdbc.update(
                "UPDATE transcript_analysis_runs SET completed_at = ?::timestamptz, completion_order = ? WHERE id = ?",
                run["completedAt"].textValue(),
                run["completionOrder"].longValue(),
                run["runId"].textValue(),
            )
            val change = proposals.saveChange(ProposalChange.create(noteId, run["runId"].textValue(), "{}"))
            facts["proposals"].forEach { raw ->
                val proposal = proposals.saveProposal(
                    Proposal.first(
                        raw["proposalId"].textValue(),
                        requireNotNull(change.id),
                        ProposalKind.valueOf(raw["kind"].textValue()),
                        raw["content"].textValue(),
                        raw["originSequence"].longValue(),
                        raw["metadata"].textValue(),
                    ),
                )
                raw["citations"].forEach { citation ->
                    proposals.saveCitationIfAbsent(
                        ProposalCitation.of(
                            proposal.key,
                            citation["segmentId"].textValue(),
                            CitationRole.valueOf(citation["role"].textValue()),
                            requireNotNull(change.id),
                            citation["metadata"].textValue(),
                        ),
                    )
                }
            }
        }
        jdbc.update(
            "INSERT INTO diarization_jobs(id, note_id, stage, outcome, mapped_at, created_at, updated_at) " +
                "VALUES (?, ?, 'AWAITING_REVIEW', 'SUCCEEDED', now(), now(), now())",
            facts["diarization"]["jobId"].textValue(),
            noteId,
        )
        facts["utterances"].forEach {
            jdbc.update(
                "INSERT INTO diarization_segment_mappings(job_id, segment_id, speaker_label) VALUES (?, ?, NULL)",
                facts["diarization"]["jobId"].textValue(),
                it["segmentId"].textValue(),
            )
        }
        jdbc.update(
            "INSERT INTO meeting_reviews(id, note_id, revision, created_at, updated_at) VALUES (?, ?, ?, now(), now())",
            review["id"].textValue(),
            noteId,
            review["revision"].longValue(),
        )
        review["items"].forEach { item ->
            val original = item["originalProposalRef"]
            jdbc.update(
                "INSERT INTO meeting_review_items(item_id, review_id, revision, kind, content, included, " +
                    "proposal_id, proposal_revision, authored_by_user_id, edited, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL, false, now(), now())",
                item["reference"]["itemId"].textValue(),
                review["id"].textValue(),
                item["reference"]["revision"].longValue(),
                item["kind"].textValue(),
                item["content"].textValue(),
                item["included"].booleanValue(),
                original["proposalId"].textValue(),
                original["revision"].longValue(),
            )
            item["citations"].forEach {
                jdbc.update(
                    "INSERT INTO meeting_review_item_citations(item_id, segment_id, role) VALUES (?, ?, ?)",
                    item["reference"]["itemId"].textValue(),
                    it["segmentId"].textValue(),
                    it["role"].textValue(),
                )
            }
        }
        assertThat(mapper.readTree(mapper.writeValueAsString(sourceReader(member.userId, noteId)))).isEqualTo(source)
        requests.save(
            MeetingAnalysisRequest.create(
                initial["requestId"].textValue(),
                noteId,
                member.userId,
                sourceBody,
                initialBody,
            ),
        )
        var requestBody = initialBody
        var firstRun: String? = null
        var firstResult: String? = null
        listOf("review-meeting", "evaluation-retry-1", "evaluation-retry-2").forEachIndexed { index, name ->
            val callbackBody = resource("$name.callback.json")
            val callback = mapper.readTree(callbackBody)
            val requestId = mapper.readTree(requestBody)["requestId"].textValue()
            repeat(2) {
                given().header("X-Internal-Token", "test-internal-token").body(callbackBody)
                    .post("/internal/v1/callbacks/meeting-analyses/$requestId").then().statusCode(204)
            }
            record(requestId, responseReader.read(resource("$name.receipt.json")))
            assertThat(requests.findById(requestId)?.callbackBody).isEqualTo(callbackBody)
            if (index == 0) {
                firstRun = callback["runId"].textValue()
                firstResult = callback["regions"][0]["resultVersion"].textValue()
                assertThat(callback["regions"][0]["status"].textValue()).isEqualTo("SUCCEEDED")
                assertThat(callback["regions"][1]["status"].textValue()).isEqualTo("FAILED")
                assertThat(callback["regions"][0]["result"]["contexts"].single()["proposal"])
                    .isEqualTo(review["items"].single()["reference"])
            } else {
                val retained = callback["retainedResults"].single()
                assertThat(retained["runId"].textValue()).isEqualTo(firstRun)
                assertThat(retained["resultVersion"].textValue()).isEqualTo(firstResult)
                assertThat(callback["regions"].single()["status"].textValue())
                    .isEqualTo(if (index == 1) "FAILED" else "SUCCEEDED")
            }
            if (index < 2) {
                val expected = resource("evaluation-retry-${index + 1}.request.json")
                requestBody = capture(
                    member.userId,
                    noteId,
                    mapper.readTree(expected)["requestId"].textValue(),
                    review["revision"].longValue(),
                    requestId,
                    listOf(MeetingAnalysisRegion.EVALUATION),
                )
                assertThat(mapper.readTree(requestBody)["inputs"]).isEqualTo(initial["inputs"])
                assertThat(requestBody).isEqualTo(expected)
            }
        }
    }

    private fun resource(name: String): String = requireNotNull(
        javaClass.getResourceAsStream("/contracts/meeting-analysis/review-exchange/$name"),
    ).bufferedReader().use { it.readText() }
}
