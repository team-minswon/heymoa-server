package com.heymoa.diarization.presentation.api

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * **응답이 화자 목록 전체다.** 한 명을 연결하면 다른 화자에게서 그 사람이 떨어지므로
 * 부분 응답으로는 화면이 안 맞는다.
 */
class SpeakerControllerApiTest(
    private val fixtures: Fixtures,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val participantRepository: NoteParticipantRepository,
) : AbstractApiTest() {
    private lateinit var noteId: String
    private lateinit var caller: User

    /** 화자 둘(A·B)이 붙은 회의를 만든다. 참석자는 부른 사람 하나. */
    @Transactional
    fun prepareMappedNote(): Pair<String, String> {
        val fixture = fixtures.memberWithNote()
        noteId = fixture.noteId
        caller = fixture.user
        participantRepository.saveAll(listOf(NoteParticipant.member(noteId, fixture.userId)))
        val job = jobRepository.save(
            DiarizationJob.create(noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) },
        )
        val jobId = requireNotNull(job.id)
        val sessionId = requireNotNull(
            sessionRepository.save(TranscriptionSession.create(noteId, null, Instant.parse("2026-08-01T00:00:00Z"))).id,
        )
        turnRepository.saveAll(
            listOf(
                DiarizationTurn.create(jobId, noteId, "A", 0, 4_000),
                DiarizationTurn.create(jobId, noteId, "B", 5_000, 9_000),
            ),
        )
        segmentRepository.save(TranscriptSegment.create(sessionId, noteId, 1, "가", 0, 4_000))
            .apply { assignSpeaker("A") }
        segmentRepository.save(TranscriptSegment.create(sessionId, noteId, 2, "나", 5_000, 9_000))
            .apply { assignSpeaker("B") }
        return noteId to fixture.userId
    }

    private fun assign(label: String, targetUserId: String?) = given()
        .cookie(cookieName(), accessToken(caller))
        .contentType(ContentType.JSON)
        .body(mapOf("userId" to targetUserId))
        .put("/v1/notes/$noteId/speakers/$label")
        .then()

    @Test
    fun `여러 화자를 한 요청으로 지정하면 갱신된 전체 목록을 돌려준다`() {
        val (_, userId) = prepareMappedNote()

        given().cookie(cookieName(), accessToken(caller))
            .contentType(ContentType.JSON)
            .body(
                mapOf(
                    "assignments" to listOf(
                        mapOf("label" to "A", "userId" to userId),
                        mapOf("label" to "B"),
                    ),
                ),
            )
            .put("/v1/notes/$noteId/speakers")
            .then().statusCode(200)
            .body("data.speakers.size()", equalTo(2))
            .body("data.speakers.find { it.label == 'A' }.assignedParticipantId", notNullValue())
            .body("data.speakers.find { it.label == 'A' }.confirmed", equalTo(true))
            .body("data.speakers.find { it.label == 'B' }.assignedParticipantId", nullValue())
            .body("data.speakers.find { it.label == 'B' }.confirmed", equalTo(true))
    }

    @Test
    fun `화자에 참석자를 연결하면 목록 전체가 온다`() {
        val (_, userId) = prepareMappedNote()

        assign("A", userId)
            .statusCode(200)
            .body("data.speakers.size()", equalTo(2))
            .body("data.speakers.find { it.label == 'A' }.assignedParticipantId", notNullValue())
            .body("data.speakers.find { it.label == 'A' }.confirmed", equalTo(true))
            // 아직 안 본 화자는 confirmed 가 false 다 — 「참석자 아님」과 갈린다
            .body("data.speakers.find { it.label == 'B' }.confirmed", equalTo(false))
    }

    @Test
    fun `한 사람이 여러 화자를 맡을 수 있다`() {
        // **V41 이 유니크를 뗐다.** pyannote 가 한 사람을 둘로 쪼갠 회의에서, 「이 둘은 같은
        // 사람」이 사람이 할 수 있는 유일한 정정이다. 예전에는 두 번째를 붙이면 첫 번째가 비었다
        val (_, userId) = prepareMappedNote()
        assign("A", userId).statusCode(200)

        assign("B", userId)
            .statusCode(200)
            .body("data.speakers.find { it.label == 'B' }.assignedParticipantId", notNullValue())
            // 앞 화자가 그대로 남는다 — 예전에는 여기가 null 이었다
            .body("data.speakers.find { it.label == 'A' }.assignedParticipantId", notNullValue())
            .body("data.speakers.find { it.label == 'A' }.confirmed", equalTo(true))
            // **둘이 같은 사람이다.** 라벨만 다르고 참여 기록은 하나다
            .body(
                "data.speakers.findAll { it.assignedParticipantId != null }" +
                    ".assignedParticipantId.unique().size()",
                equalTo(1),
            )
    }

    @Test
    fun `참석자 아님으로 확정하면 이름이 비고 확인은 남는다`() {
        prepareMappedNote()

        assign("A", null)
            .statusCode(200)
            .body("data.speakers.find { it.label == 'A' }.assignedParticipantId", nullValue())
            .body("data.speakers.find { it.label == 'A' }.assignedName", nullValue())
            .body("data.speakers.find { it.label == 'A' }.confirmed", equalTo(true))
    }
}
