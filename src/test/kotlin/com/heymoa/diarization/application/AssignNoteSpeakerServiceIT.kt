package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.WorkspaceGuestRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceGuest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 계정 없는 사람이 실제로 화자에 붙는가 (APP-491).
 *
 * **APP-490 이 못 지킨 자리다.** 그때는 화자 지정 계약이 계정 식별자로 대상을 받아서 임시
 * 참여자를 가리킬 방법이 아예 없었다. 여기서 그 계약이 참여 기록 식별자로 바뀌고, 그러자
 * 저장은 한 줄도 안 바뀐 채로 계정 없는 사람이 붙는다 — APP-421 이 대상을 계정이 아니라
 * 참여 기록으로 저장해 둔 덕이다.
 */
class AssignNoteSpeakerServiceIT(
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val diarizationView: DiarizationViewHandler,
    private val speakerContext: SpeakerContextHandler,
    private val participantHandler: NoteParticipantHandler,
    private val participantRepository: NoteParticipantRepository,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val workspaceGuestRepository: WorkspaceGuestRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var workspaceFixture: com.heymoa.support.fixture.MemberWithNote
    private lateinit var noteId: String
    private lateinit var callerId: String
    private lateinit var callerParticipantId: String

    /** 화자 셋(A·B·C)이 붙은 회의. 참석자는 부른 사람 하나다. */
    @BeforeEach
    fun prepare() {
        val fixture = fixtures.memberWithNote()
        workspaceFixture = fixture
        noteId = fixture.noteId
        callerId = fixture.userId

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

        participantRepository.saveAll(listOf(NoteParticipant.member(noteId, callerId)))
        callerParticipantId = requireNotNull(participantRepository.findByNoteIdAndUserId(noteId, callerId)?.id)
    }

    private fun speakers(): Map<String, NoteTranscript.Diarization.Speaker> =
        diarizationView.of(noteId).speakers.associateBy { it.label }

    private fun addGuest(displayName: String): String {
        val participants = createGuestParticipant(
            CreateNoteGuestParticipantCommand(callerId, noteId, displayName),
        ).participants
        return participants.single { it.name == displayName }.participantId
    }

    /** 이 이슈의 핵심 — 계정 없는 사람이 화자에 붙고 이름이 나온다. */
    @Test
    fun `임시 참여자를 화자에 붙이면 화자 목록에 그 이름이 나온다`() {
        val guestParticipantId = addGuest("박서준")

        assignNoteSpeaker(callerId, noteId, "B", targetParticipantId = guestParticipantId)

        with(speakers().getValue("B")) {
            assertThat(assignedParticipantId).isEqualTo(guestParticipantId)
            assertThat(assignedName).isEqualTo("박서준")
            assertThat(confirmed).isTrue()
            // **겸용 필드는 빈다.** 임시 참여자에는 계정이 없다. 조인을 빼먹었다면 이름도
            // 함께 null 이 되어 「이름 안 붙임」과 구분이 안 됐을 자리다.
            assertThat(assignedUserId).isNull()
        }
    }

    @Test
    fun `계정 참여자를 붙이면 겸용 필드와 새 필드가 같은 사람을 가리킨다`() {
        assignNoteSpeaker(callerId, noteId, "A", targetParticipantId = callerParticipantId)

        with(speakers().getValue("A")) {
            assertThat(assignedParticipantId).isEqualTo(callerParticipantId)
            assertThat(assignedUserId).isEqualTo(callerId)
            assertThat(assignedName).isEqualTo("테스트")
        }
    }

    /** 겸용 경로. server 를 먼저 배포해도 옛 web 의 화자 지정이 깨지면 안 된다. */
    @Test
    fun `옛 userId 경로로 붙여도 새 필드가 함께 채워진다`() {
        assignNoteSpeaker(callerId, noteId, "A", targetUserId = callerId)

        with(speakers().getValue("A")) {
            assertThat(assignedParticipantId).isEqualTo(callerParticipantId)
            assertThat(assignedUserId).isEqualTo(callerId)
        }
    }

    /**
     * **이 이슈가 뒤집은 전제다.** V27 의 `uk_speaker_assignments_note_participant` 는 한 사람이
     * 두 화자일 수 없게 막았고, 새로 붙이면 앞 화자에서 조용히 떨어졌다. V41 이 그 유니크를 뗀다.
     *
     * pyannote 가 한 사람을 둘로 쪼개는 일이 실제로 있다 — 3명 회의를 4명으로 나눈다. 그때
     * 사람이 할 수 있는 유일한 정정이 「이 둘은 같은 사람」인데, 옛 동작에서는 두 번째를 붙이는
     * 순간 첫 번째가 비어 **고칠수록 나빠졌다.**
     */
    @Test
    fun `같은 임시 참여자를 여러 화자에 붙일 수 있다`() {
        val guestParticipantId = addGuest("박서준")
        assignNoteSpeaker(callerId, noteId, "B", targetParticipantId = guestParticipantId)

        assignNoteSpeaker(callerId, noteId, "C", targetParticipantId = guestParticipantId)

        val speakers = speakers()
        assertThat(speakers.getValue("C").assignedParticipantId).isEqualTo(guestParticipantId)
        assertThat(speakers.getValue("C").assignedName).isEqualTo("박서준")
        // **앞 화자가 그대로 남는다.** 예전에는 여기가 null 이었다
        assertThat(speakers.getValue("B").assignedParticipantId).isEqualTo(guestParticipantId)
        assertThat(speakers.getValue("B").assignedName).isEqualTo("박서준")
    }

    /** 계정 있는 멤버도 같다 — 유니크가 참여 기록 기준이라 계정 여부를 안 가렸다. */
    @Test
    fun `같은 멤버도 여러 화자를 맡을 수 있다`() {
        assignNoteSpeaker(callerId, noteId, "A", targetParticipantId = callerParticipantId)

        assignNoteSpeaker(callerId, noteId, "B", targetParticipantId = callerParticipantId)

        val speakers = speakers()
        assertThat(speakers.getValue("A").assignedParticipantId).isEqualTo(callerParticipantId)
        assertThat(speakers.getValue("B").assignedParticipantId).isEqualTo(callerParticipantId)
    }

    /** 「붙은 사람 없음」은 사람이 확정한 답이라 참여자를 바꿔도 지워지면 안 된다. */
    @Test
    fun `붙은 사람 없음으로 확정한 화자는 임시 참여자를 더해도 남는다`() {
        assignNoteSpeaker(callerId, noteId, "C")

        addGuest("박서준")

        with(speakers().getValue("C")) {
            assertThat(confirmed).isTrue()
            assertThat(assignedParticipantId).isNull()
        }
    }

    /** 식별자만 있으면 보낼 수 있는 값이라, 화면 밖 직접 요청이 신뢰 경계다. */
    @Test
    fun `다른 회의의 참여 기록은 붙일 수 없다`() {
        val other = fixtures.memberWithNote()
        val outsider = requireNotNull(
            participantRepository.saveAll(listOf(NoteParticipant.member(other.noteId, other.userId))).single().id,
        )

        assertThatThrownBy { assignNoteSpeaker(callerId, noteId, "A", targetParticipantId = outsider) }
            .isInstanceOf(ParticipantNotInNoteException::class.java)
    }

    @Test
    fun `참여 기록과 계정을 함께 보내면 거절한다`() {
        assertThatThrownBy {
            assignNoteSpeaker(
                callerId,
                noteId,
                "A",
                targetParticipantId = callerParticipantId,
                targetUserId = callerId,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    /**
     * **heymoa-ai 는 안 바뀐다.** 화자 이름이 문자열 지도로 넘어가서 임시 참여자의 이름이
     * 기존 모양 그대로 흐른다 — 이 프로젝트가 ai 레포에 몫을 안 준 근거다.
     */
    @Test
    fun `임시 참여자 이름이 분석 요청의 화자 지도에 그대로 실린다`() {
        val guestParticipantId = addGuest("박서준")
        assignNoteSpeaker(callerId, noteId, "B", targetParticipantId = guestParticipantId)

        val context = speakerContext.of(noteId)

        assertThat(context.state).isEqualTo(SpeakerContextHandler.State.NAMED)
        assertThat(context.nameOf("B")).isEqualTo("박서준")
        // 이름이 없는 화자는 라벨로 간다. 임시 참여자만 특별 취급하지 않는다.
        assertThat(context.nameOf("A")).isEqualTo("화자 A")
    }

    /** 만든 임시 참여자가 참여자 목록에도 곧바로 보여야 화면이 후보로 세울 수 있다. */
    @Test
    fun `화자에 붙인 임시 참여자가 참여자 목록에도 있다`() {
        val guestParticipantId = addGuest("박서준")
        assignNoteSpeaker(callerId, noteId, "B", targetParticipantId = guestParticipantId)

        val participants = participantHandler.resolve(noteId)

        assertThat(participants.map { it.participantId }).contains(guestParticipantId)
        assertThat(participants.single { it.participantId == guestParticipantId }.guestId).isNotNull()
    }

    /**
     * **참석자가 아니어도 고칠 수 있다.** 회의록을 정리하는 사람이 그 회의에 안 들어간 경우가
     * 흔하고, 고칠 자격을 참석 여부로 묶으면 그 사람이 아무것도 못 고친다. 누가 고쳤는지는
     * `edited_by_user_id` 가 남긴다.
     */
    @Test
    fun `참석자가 아닌 멤버도 화자를 바꾼다`() {
        val outsider = requireNotNull(fixtures.addMember(workspaceFixture.workspace).id)

        assignNoteSpeaker(outsider, noteId, "A", targetParticipantId = callerParticipantId)

        assertThat(speakers().getValue("A").assignedParticipantId).isEqualTo(callerParticipantId)
    }

    /** 완화가 노트 접근 자체를 뚫지는 않는다. 워크스페이스 밖은 그대로 막힌다. */
    @Test
    fun `워크스페이스 멤버가 아니면 화자를 바꿀 수 없다`() {
        val stranger = requireNotNull(fixtures.user().id)

        assertThatThrownBy {
            assignNoteSpeaker(stranger, noteId, "A", targetParticipantId = callerParticipantId)
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    /**
     * 후보가 워크스페이스 멤버 전원으로 넓어지면서 생긴 자리다. 아직 참여자가 아닌 멤버에게는
     * 화자 지정이 가리킬 참여 기록이 **없어서**, 서버가 같은 요청 안에서 만든다.
     */
    @Test
    fun `참여자가 아닌 멤버를 화자에 붙이면 참여자로도 등록된다`() {
        val outsider = requireNotNull(fixtures.addMember(workspaceFixture.workspace).id)
        assertThat(participantRepository.findByNoteIdAndUserId(noteId, outsider)).isNull()

        assignNoteSpeaker(callerId, noteId, "A", targetUserId = outsider)

        val joined = requireNotNull(participantRepository.findByNoteIdAndUserId(noteId, outsider))
        assertThat(speakers().getValue("A").assignedParticipantId).isEqualTo(joined.id)
    }

    /** 두 번 붙여도 참여 기록은 하나다 — 두 번째는 이미 있는 것을 그대로 쓴다. */
    @Test
    fun `같은 멤버를 두 화자에 붙여도 참여 기록은 하나만 생긴다`() {
        val outsider = requireNotNull(fixtures.addMember(workspaceFixture.workspace).id)

        assignNoteSpeaker(callerId, noteId, "A", targetUserId = outsider)
        assignNoteSpeaker(callerId, noteId, "B", targetUserId = outsider)

        val joined = requireNotNull(participantRepository.findByNoteIdAndUserId(noteId, outsider))
        assertThat(participantRepository.findAllByNoteId(noteId).filter { it.userId == outsider }).hasSize(1)
        assertThat(speakers().getValue("A").assignedParticipantId).isEqualTo(joined.id)
        assertThat(speakers().getValue("B").assignedParticipantId).isEqualTo(joined.id)
    }

    /**
     * 화면이 **같은 이름을 하나 더 만드는 것**을 막는 자리다. 이 회의에 아직 없는 워크스페이스
     * 임시 참여자를 고를 수 있어야, 사람이 「＋ 추가」 대신 그 사람을 고른다.
     */
    @Test
    fun `이 회의에 없는 임시 참여자를 화자에 붙이면 참여자로도 등록된다`() {
        val guestId = requireNotNull(
            workspaceGuestRepository.save(
                WorkspaceGuest.create(workspaceFixture.workspace.id!!, "박서준"),
            ).id,
        )
        assertThat(participantRepository.findByNoteIdAndGuestId(noteId, guestId)).isNull()

        assignNoteSpeaker(callerId, noteId, "A", targetGuestId = guestId)

        val joined = requireNotNull(participantRepository.findByNoteIdAndGuestId(noteId, guestId))
        assertThat(speakers().getValue("A").assignedParticipantId).isEqualTo(joined.id)
        assertThat(speakers().getValue("A").assignedName).isEqualTo("박서준")
    }

    /** 임시 참여자도 워크스페이스가 소유한다. 남의 워크스페이스 것은 못 붙인다. */
    @Test
    fun `다른 워크스페이스의 임시 참여자는 화자로 못 붙인다`() {
        val otherWorkspace = fixtures.workspace()
        val guestId = requireNotNull(
            workspaceGuestRepository.save(WorkspaceGuest.create(otherWorkspace.id!!, "박서준")).id,
        )

        assertThatThrownBy {
            assignNoteSpeaker(callerId, noteId, "A", targetGuestId = guestId)
        }.isInstanceOf(ParticipantNotInNoteException::class.java)

        assertThat(participantRepository.findByNoteIdAndGuestId(noteId, guestId)).isNull()
    }

    /** 자동 등록이 워크스페이스 경계를 뚫지는 않는다. */
    @Test
    fun `워크스페이스 멤버도 참여자도 아닌 계정은 화자로 못 붙인다`() {
        val stranger = requireNotNull(fixtures.user().id)

        assertThatThrownBy {
            assignNoteSpeaker(callerId, noteId, "A", targetUserId = stranger)
        }.isInstanceOf(ParticipantNotInNoteException::class.java)

        assertThat(participantRepository.findByNoteIdAndUserId(noteId, stranger)).isNull()
    }
}
