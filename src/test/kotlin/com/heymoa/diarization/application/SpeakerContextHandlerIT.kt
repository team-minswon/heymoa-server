package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 분석 요청에 실을 화자 정보 (APP-421). **이 값 하나가 heymoa-ai 가 받을 지시를 고른다**
 * (APP-423) — 담당자를 뽑지 마라 / `화자 B` 로 적어라 / `민수: 배포…` 로 적어라.
 *
 * 틀리면 모델이 **담당자를 지어낸다.** 「배포는 제가 할게요」의 「제가」가 누군지 모르는데
 * 이름을 단다. 그래서 지키는 것이 품질이 아니라 **거짓 방지**다.
 *
 * `DiarizationViewHandler` 를 진짜로 태운다 — 판정이 화자 목록에서 나오므로, 목으로
 * 가리면 「어떤 회의가 어떤 상태가 되는가」가 통째로 안 보인다.
 */
class SpeakerContextHandlerIT(
    private val handler: SpeakerContextHandler,
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val assignSegmentSpeaker: AssignSegmentSpeakerService,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val participantRepository: NoteParticipantRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var noteId: String
    private lateinit var caller: User
    private lateinit var firstSegmentId: String

    /** 화자 둘(A·B)이 붙은 회의. 참석자는 부른 사람 하나이고 아직 아무도 확인 안 했다. */
    @Transactional
    fun prepareMappedNote() {
        val fixture = fixtures.memberWithNote()
        noteId = fixture.noteId
        caller = fixture.user
        participantRepository.saveAll(listOf(NoteParticipant.member(noteId, fixture.userId)))
        val jobId = requireNotNull(
            jobRepository.save(
                DiarizationJob.create(noteId).apply {
                    startAssembling("t", Instant.parse("2026-08-01T01:00:00Z"))
                    recordMerged("k", 16_000, false)
                    recordSubmitted("p-1", Instant.parse("2026-08-01T00:00:00Z"))
                    awaitReview(DiarizationOutcome.SUCCEEDED)
                },
            ).id,
        )
        val sessionId = requireNotNull(
            sessionRepository.save(TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z"))).id,
        )
        turnRepository.saveAll(
            listOf(
                DiarizationTurn.create(jobId, noteId, "A", 0, 4_000),
                DiarizationTurn.create(jobId, noteId, "B", 5_000, 9_000),
            ),
        )
        // **라벨을 붙인 뒤에 저장한다.** `save(...).apply { assignSpeaker(...) }` 는 저장 뒤에
        // 엔티티만 고치는 것이라, 이 테스트의 트랜잭션 밖에서 읽는 서비스에는 라벨이 안 보인다.
        firstSegmentId = requireNotNull(
            segmentRepository
                .save(TranscriptSegment.create(sessionId, noteId, 1, "가", 0, 4_000).apply { assignSpeaker("A") })
                .id,
        )
        segmentRepository.save(TranscriptSegment.create(sessionId, noteId, 2, "나", 5_000, 9_000))
            .apply { assignSpeaker("B") }
    }

    /** 분리를 아예 안 한 회의. PRO-32 이전 회의가 전부 여기다. */
    @Test
    fun `화자가 없으면 NONE 이고 이름을 아예 안 싣는다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)

        val context = handler.of(noteId)

        assertThat(context.state).isEqualTo(SpeakerContextHandler.State.NONE)
        assertThat(context.namesByLabel).isEmpty()
    }

    /**
     * **`null` 이 아니라 키를 뺀다.** `null` 을 실으면 ai 쪽에서 문자열 `"null"` 이 되어
     * 담당자가 `null` 인 실행 항목이 나온다.
     */
    @Test
    fun `모르는 라벨과 라벨 없는 발화에는 이름을 안 준다`() {
        prepareMappedNote()

        val context = handler.of(noteId)

        assertThat(context.nameOf(null)).isNull()
        assertThat(context.nameOf("Z")).isNull()
    }

    /**
     * 아직 아무도 확인 안 했어도 **라벨은 값이 있다** — 실행 항목에 `화자 B` 가 담기면
     * 나중에 사람이 이름을 붙이는 순간 채워지고, 그게 붙일 이유가 된다.
     */
    @Test
    fun `아무도 확인 안 했으면 LABELED 이고 라벨을 이름 자리에 넣는다`() {
        prepareMappedNote()

        val context = handler.of(noteId)

        assertThat(context.state).isEqualTo(SpeakerContextHandler.State.LABELED)
        assertThat(context.nameOf("A")).isEqualTo("화자 A")
        assertThat(context.nameOf("B")).isEqualTo("화자 B")
    }

    /**
     * **일부만 확인해도 상태를 안 낮춘다.** 「전원 확인」으로 좁히면 외부 참석자가 낀 회의가
     * 영영 `LABELED` 에 갇힌다 — 고객 인터뷰가 전부 그렇다.
     */
    @Test
    fun `한 명만 확인해도 NAMED 다`() {
        prepareMappedNote()

        assignNoteSpeaker(requireNotNull(caller.id), noteId, "A", targetUserId = requireNotNull(caller.id))

        val context = handler.of(noteId)
        assertThat(context.state).isEqualTo(SpeakerContextHandler.State.NAMED)
        assertThat(context.nameOf("A")).isEqualTo(caller.name)
        // 확인 안 한 화자는 라벨 그대로다. 여기가 이름으로 바뀌면 모델이 지어낸 것이 된다
        assertThat(context.nameOf("B")).isEqualTo("화자 B")
    }

    /**
     * **라벨엔 아무도 안 붙었는데 발화 한 줄만 고친 회의도 `NAMED` 다** (V41).
     *
     * 그 한 줄을 고친 것도 사람이 답한 것이라, `LABELED` 로 두면 요약이 「아직 아무도 확인 안
     * 했다」로 읽는다. 그 사람은 **어느 라벨에도 안 붙어 있어** 화자 목록으로는 이름을 못
     * 찾으므로 참여자 목록에서 가져온다 — 그 경로가 실제로 도는지가 여기서만 보인다.
     */
    @Test
    fun `발화 하나만 지정해도 NAMED 다`() {
        prepareMappedNote()
        val callerId = requireNotNull(caller.id)
        val participantId = requireNotNull(participantRepository.findByNoteIdAndUserId(noteId, callerId)?.id)

        assignSegmentSpeaker(callerId, noteId, firstSegmentId, targetParticipantId = participantId)

        val context = handler.of(noteId, setOf(participantId))
        assertThat(context.state).isEqualTo(SpeakerContextHandler.State.NAMED)
        // 라벨 쪽은 아무도 안 붙었으므로 그대로 라벨이다
        assertThat(context.nameOf("A")).isEqualTo("화자 A")
        // 그 줄만은 사람 이름이다 — 화자 목록엔 없고 참여자 목록에서 온다
        assertThat(context.nameOf("A", participantId)).isEqualTo(caller.name)
    }

    /**
     * 「참석자 아님」도 사람이 답한 것이지만 **이름은 없다.** 그 사람이 누구인지 우리가
     * 모르므로 라벨로 남아야 한다.
     */
    @Test
    fun `참석자 아님으로 확정한 화자는 이름이 안 붙는다`() {
        prepareMappedNote()

        assignNoteSpeaker(requireNotNull(caller.id), noteId, "A", targetUserId = null)

        val context = handler.of(noteId)
        assertThat(context.state).isEqualTo(SpeakerContextHandler.State.LABELED)
        assertThat(context.nameOf("A")).isEqualTo("화자 A")
    }
}
