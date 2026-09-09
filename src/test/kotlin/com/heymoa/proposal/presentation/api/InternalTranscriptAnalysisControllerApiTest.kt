package com.heymoa.proposal.presentation.api

import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class InternalTranscriptAnalysisControllerApiTest(
    private val fixtures: Fixtures,
    private val runs: TranscriptAnalysisRunRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
) : AbstractApiTest() {
    @Test
    fun `본문의 잘못된 TSID는 run 접수 전에 거부합니다`() {
        val f = fixtures.memberWithNote()
        val deltas = listOf(
            """{"operation":"CORRECT","targetProposalId":"ZZZZZZZZZZZZZ","expectedTargetRevision":1,"content":"수정"}""",
            """{"operation":"CREATE","resultKind":"ISSUE","content":"새 내용","citations":[{"segmentId":"ZZZZZZZZZZZZZ","role":"SUPPORTS"}]}""",
        )
        for (delta in deltas) {
            val id = TSID.Factory.getTsid().toString()
            given().header("X-Internal-Token", "test-internal-token")
                .body("""{"fromSequence":1,"toSequence":1,"deltas":[$delta],"drops":[]}""")
                .put("/internal/v1/notes/${f.noteId}/transcript-analysis-runs/$id")
                .then().statusCode(400)
            assertThat(runs.findById(id)).isNull()
        }
    }

    @Test
    fun `TSID 범위를 넘은 run ID는 접수 전에 거부합니다`() {
        val f = fixtures.memberWithNote()
        val session = sessions.save(TranscriptionSession.create(f.noteId, Instant.now()))
        segments.save(TranscriptSegment.create(requireNotNull(session.id), f.noteId, 1, "합성 전사", 0, 1_000))
        val invalid = "ZZZZZZZZZZZZZ"
        assertThat(TSID.isValid(invalid)).isFalse()
        given().header("X-Internal-Token", "test-internal-token")
            .body("""{"fromSequence":1,"toSequence":1,"deltas":[],"drops":[]}""")
            .put("/internal/v1/notes/${f.noteId}/transcript-analysis-runs/$invalid")
            .then().statusCode(400)
        assertThat(runs.findById(invalid)).isNull()
    }
}
