package com.heymoa.note.application

import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 참여자를 바꿨을 때 화자 매핑이 어떻게 되는가 (APP-480).
 *
 * **목으로는 절대 안 잡히는 결함이라 IT 여야 한다.** 매핑을 지운 것은 서비스 코드가 아니라
 * `speaker_assignments.participant_id` 에 걸린 `ON DELETE CASCADE` 였다. 참여자 행을 전부
 * 지우고 다시 넣는 구현이 남는 사람의 `note_participants.id` 까지 새로 발급하면서, DB 가
 * 그 노트의 화자 연결을 통째로 지웠다. 진짜 Postgres 를 태워야 이게 보인다.
 *
 * 판정을 `DiarizationViewHandler` 로 하는 이유는 **화면이 보는 값이 그것**이어서다 —
 * 행이 남았는지가 아니라 `assignedName` 과 `confirmed` 가 살아 있는지가 사용자가 겪는 결과다.
 */
class ReplaceNoteParticipantsServiceIT(
    private val replaceParticipants: ReplaceNoteParticipantsService,
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val diarizationView: DiarizationViewHandler,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val participantRepository: NoteParticipantRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var noteId: String
    private lateinit var callerId: String
    private lateinit var secondId: String
    private lateinit var thirdId: String

    /**
     * 화자 셋이 붙은 회의. 참여자는 둘이고 A·B 에 이름이 붙어 있다.
     * C 는 「참석자 중에 없다」로 확정한 자리다 (`participant_id IS NULL`).
     */
    @BeforeEach
    fun prepare() {
        val fixture = fixtures.memberWithNote()
        noteId = fixture.noteId
        callerId = fixture.userId
        secondId = requireNotNull(fixtures.addMember(fixture.workspace, "둘").id)
        thirdId = requireNotNull(fixtures.addMember(fixture.workspace, "셋").id)

        val jobId = requireNotNull(
            jobRepository.save(
                DiarizationJob.create(noteId).apply {
                    startAssembling("t", Instant.parse("2026-08-25T01:00:00Z"))
                    recordMerged("k", 16_000, false)
                    recordSubmitted("p-1", Instant.parse("2026-08-25T00:00:00Z"))
                    awaitReview(DiarizationOutcome.SUCCEEDED)
                },
            ).id,
        )
        val sessionId = requireNotNull(
            sessionRepository.save(TranscriptionSession.create(noteId, Instant.parse("2026-08-25T00:00:00Z"))).id,
        )
        turnRepository.saveAll(
            listOf(
                DiarizationTurn.create(jobId, noteId, "A", 0, 4_000),
                DiarizationTurn.create(jobId, noteId, "B", 5_000, 9_000),
                DiarizationTurn.create(jobId, noteId, "C", 10_000, 14_000),
            ),
        )
        listOf("A" to 0L, "B" to 5_000L, "C" to 10_000L).forEachIndexed { index, (label, start) ->
            segmentRepository.save(
                TranscriptSegment.create(sessionId, noteId, index + 1L, "말", start, start + 4_000)
                    .apply { assignSpeaker(label) },
            )
        }

        participantRepository.saveAll(
            listOf(NoteParticipant.of(noteId, callerId), NoteParticipant.of(noteId, secondId)),
        )
        assignNoteSpeaker(callerId, noteId, "A", callerId)
        assignNoteSpeaker(callerId, noteId, "B", secondId)
        assignNoteSpeaker(callerId, noteId, "C", null)
    }

    private fun speakers(): Map<String, NoteTranscript.Diarization.Speaker> =
        diarizationView.of(noteId).speakers.associateBy { it.label }

    private fun replaceWith(vararg userIds: String) =
        replaceParticipants(ReplaceNoteParticipantsCommand(callerId, noteId, userIds.toList()))

    @Test
    fun `참여자를 한 명 추가해도 기존 화자 매핑이 그대로 남는다`() {
        replaceWith(callerId, secondId, thirdId)

        val speakers = speakers()
        assertThat(speakers.getValue("A").assignedUserId).isEqualTo(callerId)
        assertThat(speakers.getValue("B").assignedUserId).isEqualTo(secondId)
        assertThat(speakers.getValue("B").assignedName).isEqualTo("둘")
        assertThat(speakers.values).allMatch { it.confirmed }
    }

    @Test
    fun `참여자 목록을 그대로 다시 저장해도 매핑이 남는다`() {
        replaceWith(secondId, callerId)

        val speakers = speakers()
        assertThat(speakers.getValue("A").assignedUserId).isEqualTo(callerId)
        assertThat(speakers.getValue("B").assignedUserId).isEqualTo(secondId)
    }

    @Test
    fun `화자에 연결된 참여자를 빼면 그 화자만 풀리고 나머지는 남는다`() {
        replaceWith(callerId)

        val speakers = speakers()
        assertThat(speakers.getValue("A").assignedUserId).isEqualTo(callerId)
        assertThat(speakers.getValue("B").assignedUserId).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
    }

    /**
     * **삭제와 삽입이 한 요청에 같이 있는 경우.** 전체 교체 시절 `flush()` 로 순서를 강제해야
     * 했던 자리이고(Hibernate 가 INSERT 를 DELETE 보다 먼저 낸다), 차집합으로 바꾼 뒤
     * `uk_note_participants_note_user` 와 부딪히지 않는지 확인하는 것도 여기다.
     */
    @Test
    fun `한 명을 빼고 한 명을 넣어도 남는 사람의 매핑은 살아남는다`() {
        replaceWith(callerId, thirdId)

        val speakers = speakers()
        assertThat(speakers.getValue("A").assignedUserId).isEqualTo(callerId)
        assertThat(speakers.getValue("A").assignedName).isEqualTo("테스트")
        assertThat(speakers.getValue("B").assignedUserId).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
        assertThat(speakers.getValue("C").confirmed).isTrue()
    }

    /** 추가된 사람의 참여 기록 행이 실제로 쓸 수 있는 상태인지 — id 가 FK 로 풀려야 한다. */
    @Test
    fun `추가한 참여자를 곧바로 화자에 연결할 수 있다`() {
        replaceWith(callerId, secondId, thirdId)

        assignNoteSpeaker(callerId, noteId, "C", thirdId)

        val speakers = speakers()
        assertThat(speakers.getValue("C").assignedUserId).isEqualTo(thirdId)
        assertThat(speakers.getValue("C").assignedName).isEqualTo("셋")
        assertThat(speakers.getValue("A").assignedUserId).isEqualTo(callerId)
        assertThat(speakers.getValue("B").assignedUserId).isEqualTo(secondId)
    }

    /**
     * 뺀 순간 CASCADE 가 지운 것이라 다시 넣어도 돌아오지 않는다. **이게 맞는 동작이다** —
     * 되살리려면 「누가 어느 화자였나」를 따로 보관해야 하는데, 그건 이 표의 책임이 아니다.
     */
    @Test
    fun `뺐다가 다시 넣은 사람의 옛 매핑은 돌아오지 않는다`() {
        replaceWith(callerId)
        replaceWith(callerId, secondId)

        val speakers = speakers()
        assertThat(speakers.getValue("B").assignedUserId).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
        assertThat(speakers.getValue("A").assignedUserId).isEqualTo(callerId)
    }

    /** `participant_id IS NULL` 은 사람이 확정한 답이라 참여자를 어떻게 바꿔도 지워지면 안 된다. */
    @Test
    fun `참석자 아님으로 확정한 화자는 참여자를 전원 빼도 남는다`() {
        replaceWith()

        val speakers = speakers()
        assertThat(speakers.getValue("C").confirmed).isTrue()
        assertThat(speakers.getValue("C").assignedUserId).isNull()
        assertThat(speakers.getValue("A").confirmed).isFalse()
        assertThat(speakers.getValue("B").confirmed).isFalse()
    }
}
