package com.heymoa.transcription.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptGapRepository
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptSegment
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

class TranscriptControllerApiTest(
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentRepository,
    private val transcriptGaps: TranscriptGapRepository,
) : AbstractApiTest() {
    // D-15. 기록은 부착이 이어 쓰며 끝을 늘린다. 조회는 발화가 덮은 부분을 빼고 내준다
    @Test
    fun `노트 전사는 이어 쓴 전사 공백에서 발화가 덮은 부분을 빼고 싣는다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = fixture.noteId
        val sessionId = requireNotNull(fixtures.session(noteId).id)
        segments.save(TranscriptSegment.create(sessionId, noteId, 1, "옛 스트림의 마지막 말", 8_000, 11_000))
        val gap =
            requireNotNull(
                transcriptGaps.save(TranscriptGap.create(sessionId, 2, TranscriptGap.Kind.UNANSWERED, 0, 15_000)),
            )
        gap.extend(15_000, 20_000)
        transcriptGaps.save(gap)

        given().cookie(cookieName(), accessToken(fixture.user))
            .get("/v1/notes/$noteId/transcript")
            .then().statusCode(200)
            .body("data.transcriptGaps.size()", equalTo(2))
            .body("data.transcriptGaps[0].kind", equalTo("UNANSWERED"))
            .body("data.transcriptGaps[0].startedAtMs", equalTo(0))
            .body("data.transcriptGaps[0].endedAtMs", equalTo(8_000))
            .body("data.transcriptGaps[1].startedAtMs", equalTo(11_000))
            .body("data.transcriptGaps[1].endedAtMs", equalTo(20_000))
    }
}
