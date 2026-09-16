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
    fun `본문이 가리키는 명제와 발화가 없으면 run 을 세우지 않습니다`() {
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
                .then().statusCode(422)
            // 행은 남는다. 같은 runId 로 다시 와도 같은 거절을 돌려줘야 해서 run 이 사유를 안고 굳는다.
            assertThat(runs.findById(id)?.rejectionReason).isNotNull()
        }
    }
}
