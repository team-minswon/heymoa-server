package com.heymoa.proposal.presentation.api

import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.shared.domain.Language
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.application.ChangeUserLanguageService
import io.hypersistence.tsid.TSID
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.hasItem
import org.junit.jupiter.api.Test
import java.time.Instant

class InternalTranscriptAnalysisControllerApiTest(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val changeLanguage: ChangeUserLanguageService,
    private val start: StartTranscriptionSessionService,
    private val runs: TranscriptAnalysisRunRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
) : AbstractApiTest() {
    @Test
    fun `실시간 조회는 최초 회의 언어를 쓰며 미설정은 필드를 생략합니다`() {
        for (language in listOf(Language.EN, null)) {
            val f = fixtures.memberWithNote()
            if (language != null) changeLanguage(f.userId, language)
            val session = start(StartTranscriptionSessionCommand(f.userId, f.noteId)).session
            segments.save(TranscriptSegment.create(session.sessionId, f.noteId, 1, "결정합니다", 0, 10))
            changeLanguage(f.userId, Language.KO)
            val response = given().header("X-Internal-Token", "test-internal-token")
                .queryParam("afterSequence", 0).queryParam("toSequence", 1)
                .get("/internal/v1/notes/" + f.noteId + "/transcript-analysis-snapshot")
                .then().statusCode(200).extract().jsonPath()
            val data = response.getMap<String, Any>("data")
            if (language == null) {
                assertThat(data).doesNotContainKey("language")
            } else {
                assertThat(data["language"]).isEqualTo("en")
            }
        }
    }

    /**
     * **`runId` 는 조회 키가 아니라 그대로 `transcript_analysis_runs.id` 가 된다**(`VARCHAR(13)`).
     * 형식을 여기서 안 보면 저장에서 터져 **400 이어야 할 것이 500 으로 나간다** — ai 가 무엇을
     * 잘못 보냈는지 로그로 못 가린다.
     */
    @Test
    fun `저장될 runId 의 형식을 저장 전에 본다`() {
        val f = fixtures.memberWithNote()

        for (badId in listOf("0HZX2K7M9Q4ABXX", "짧다")) {
            given().header("X-Internal-Token", "test-internal-token")
                .body("""{"fromSequence":1,"toSequence":1,"deltas":[],"drops":[]}""")
                .put("/internal/v1/notes/${f.noteId}/transcript-analysis-runs/$badId")
                .then().statusCode(400)
        }
    }

    /**
     * ★ 이 메서드는 경로 변수에 제약(`@Tsid`)이 붙어 있어서 **본문 검증도 메서드 검증으로 올라온다.**
     * 그때 본문의 위반은 파라미터 이름(`request`) 이 아니라 실제 필드 이름으로 나가야 한다 —
     * 화면이 짚을 칸은 `fromSequence` 이지 `request` 가 아니다 (APP-669).
     */
    @Test
    fun `본문 검증이 메서드 검증으로 올라와도 실제 필드 이름이 나간다`() {
        val f = fixtures.memberWithNote()

        given().header("X-Internal-Token", "test-internal-token")
            .body("""{"fromSequence":0,"toSequence":1,"deltas":[],"drops":[]}""")
            .put("/internal/v1/notes/${f.noteId}/transcript-analysis-runs/0HZX2K7M9Q4AB")
            .then()
            .statusCode(400)
            .body("error.details.field", hasItem("fromSequence"))
    }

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
