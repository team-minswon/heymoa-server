package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.SegmentNotDiarizedException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.exception.ParticipantNotInNoteException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * 발화 하나만 다른 사람으로 고치는 경로 (V41).
 *
 * 라벨은 맞는데 그 줄 하나만 남의 말로 붙은 경우다. `AssignNoteSpeakerService` 로 라벨을
 * 통째로 옮기면 나머지 발화가 전부 틀리므로, 라벨과 별개의 자리가 필요했다.
 */
class AssignSegmentSpeakerServiceIT(
    private val assignSegmentSpeaker: AssignSegmentSpeakerService,
    private val unassignSegmentSpeaker: UnassignSegmentSpeakerService,
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val participantRepository: NoteParticipantRepository,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var workspaceFixture: com.heymoa.support.fixture.MemberWithNote
    private lateinit var noteId: String
    private lateinit var callerId: String
    private lateinit var callerParticipantId: String

    /** 화자 A 가 두 발화, B 가 한 발화, 그리고 **라벨이 안 붙은** 발화 하나. */
    private lateinit var firstA: String
    private lateinit var secondA: String
    private lateinit var onlyB: String
    private lateinit var unlabeled: String

    @BeforeEach
    fun prepare() {
        workspaceFixture = fixtures.memberWithNote()
        noteId = workspaceFixture.noteId
        callerId = workspaceFixture.userId

        val jobId = requireNotNull(
            jobRepository.save(
                DiarizationJob.create(noteId).apply { conclude(DiarizationOutcome.SUCCEEDED) },
            ).id,
        )
        val sessionId = requireNotNull(
            sessionRepository.save(TranscriptionSession.create(noteId, null, Instant.parse("2026-08-25T00:00:00Z"))).id,
        )
        turnRepository.saveAll(
            listOf(
                DiarizationTurn.create(jobId, noteId, "A", 0, 9_000),
                DiarizationTurn.create(jobId, noteId, "B", 10_000, 14_000),
            ),
        )

        fun segment(sequence: Long, label: String?, start: Long) = requireNotNull(
            segmentRepository.save(
                TranscriptSegment.create(sessionId, noteId, sequence, "말", start, start + 4_000)
                    .apply { label?.let { assignSpeaker(it) } },
            ).id,
        )
        firstA = segment(1, "A", 0)
        secondA = segment(2, "A", 5_000)
        onlyB = segment(3, "B", 10_000)
        // 겹침이 0이라 라벨이 안 붙은 발화. 화면은 여기에 메뉴를 안 띄운다
        unlabeled = segment(4, null, 15_000)

        participantRepository.saveAll(listOf(NoteParticipant.member(noteId, callerId)))
        callerParticipantId = requireNotNull(participantRepository.findByNoteIdAndUserId(noteId, callerId)?.id)
    }

    private fun overrides(): Map<String, String?> =
        transcriptQueryDao.findAllByNoteId(noteId).associate { it.segmentId to it.assignedParticipantId }

    private fun addGuest(displayName: String): String =
        createGuestParticipant(CreateNoteGuestParticipantCommand(callerId, noteId, displayName)).participants
            .single { it.name == displayName }
            .participantId

    /** 이 기능의 핵심 — 같은 라벨의 **다른 발화는 안 건드린다.** */
    @Test
    fun `한 발화에만 붙이면 같은 라벨의 다른 발화는 그대로다`() {
        val guest = addGuest("박서준")

        assignSegmentSpeaker(callerId, noteId, secondA, SpeakerTarget.Participant(guest))

        assertThat(overrides()[secondA]).isEqualTo(guest)
        assertThat(overrides()[firstA]).isNull()
        assertThat(overrides()[onlyB]).isNull()
    }

    @Test
    fun `같은 발화에 동시에 온 두 지정이 둘 다 성공한다`() {
        val target = SpeakerTarget.Participant(callerParticipantId)

        val results = runConcurrently(
            { assignSegmentSpeaker(callerId, noteId, secondA, target) },
            { assignSegmentSpeaker(callerId, noteId, secondA, target) },
        )

        assertThat(results).allSatisfy { it.getOrThrow() }
        assertThat(overrides()[secondA]).isEqualTo(callerParticipantId)
    }

    @Test
    fun `다시 부르면 같은 발화의 대상만 바뀐다`() {
        val guest = addGuest("박서준")
        assignSegmentSpeaker(callerId, noteId, secondA, SpeakerTarget.Participant(guest))

        assignSegmentSpeaker(callerId, noteId, secondA, SpeakerTarget.Participant(callerParticipantId))

        assertThat(overrides()[secondA]).isEqualTo(callerParticipantId)
    }

    /**
     * **해제는 「참석자 중에 없다」가 아니다.** 그 값은 라벨 단위에만 있다. 여기서 `null` 은
     * 「이 발화는 다시 라벨을 따른다」라, 행을 비우는 게 아니라 지운다.
     */
    @Test
    fun `개별 지정을 해제하면 다시 라벨을 따른다`() {
        val guest = addGuest("박서준")
        assignSegmentSpeaker(callerId, noteId, secondA, SpeakerTarget.Participant(guest))

        val result = unassignSegmentSpeaker(callerId, noteId, secondA)

        assertThat(result.assignedParticipantId).isNull()
        assertThat(overrides()[secondA]).isNull()
    }

    /** 없는 것을 해제해도 조용히 넘어간다 — 두 번 눌러 500 이 나면 안 된다. */
    @Test
    fun `개별 지정이 없는 발화를 해제해도 오류가 아니다`() {
        val result = unassignSegmentSpeaker(callerId, noteId, firstA)

        assertThat(result.assignedParticipantId).isNull()
    }

    /** 「모든 발화에 적용」이 말 그대로가 되는 자리. */
    @Test
    fun `그 화자에 전체 지정을 하면 개별 지정이 지워진다`() {
        val guest = addGuest("박서준")
        assignSegmentSpeaker(callerId, noteId, firstA, SpeakerTarget.Participant(guest))
        assignSegmentSpeaker(callerId, noteId, secondA, SpeakerTarget.Participant(guest))

        assignNoteSpeaker(callerId, noteId, "A", LabelAssignment.To(SpeakerTarget.Participant(callerParticipantId)))

        assertThat(overrides()[firstA]).isNull()
        assertThat(overrides()[secondA]).isNull()
    }

    /** **다른 라벨까지 쓸어가면 안 된다.** 사람이 고른 것은 이 화자의 「모든 발화」다. */
    @Test
    fun `전체 지정은 다른 화자의 개별 지정을 안 건드린다`() {
        val guest = addGuest("박서준")
        assignSegmentSpeaker(callerId, noteId, firstA, SpeakerTarget.Participant(guest))
        assignSegmentSpeaker(callerId, noteId, onlyB, SpeakerTarget.Participant(guest))

        assignNoteSpeaker(callerId, noteId, "A", LabelAssignment.To(SpeakerTarget.Participant(callerParticipantId)))

        assertThat(overrides()[firstA]).isNull()
        assertThat(overrides()[onlyB]).isEqualTo(guest)
    }

    /** 「참석자 아님」도 전체 지정이다 — 같은 규칙을 탄다. */
    @Test
    fun `참석자 아님으로 확정해도 그 화자의 개별 지정이 지워진다`() {
        val guest = addGuest("박서준")
        assignSegmentSpeaker(callerId, noteId, firstA, SpeakerTarget.Participant(guest))

        assignNoteSpeaker(callerId, noteId, "A", LabelAssignment.NotAnAttendee)

        assertThat(overrides()[firstA]).isNull()
    }

    /**
     * 화면은 라벨이 붙은 줄에만 메뉴를 띄운다. 라벨 없는 줄에 저장하면 **화면에서 다시
     * 지울 방법이 없는 행**이 남는다.
     */
    @Test
    fun `화자가 나뉘지 않은 발화에는 붙일 수 없다`() {
        assertThatThrownBy {
            assignSegmentSpeaker(callerId, noteId, unlabeled, SpeakerTarget.Participant(callerParticipantId))
        }
            .isInstanceOf(SegmentNotDiarizedException::class.java)
    }

    /** 발화 id 는 식별자만 있으면 보낼 수 있는 값이라, 여기가 신뢰 경계다. */
    @Test
    fun `다른 회의의 발화에는 붙일 수 없다`() {
        val other = fixtures.memberWithNote()
        val otherSessionId = requireNotNull(
            sessionRepository.save(
                TranscriptionSession.create(other.noteId, null, Instant.parse("2026-08-25T00:00:00Z")),
            ).id,
        )
        val outsideSegment = requireNotNull(
            segmentRepository.save(
                TranscriptSegment.create(otherSessionId, other.noteId, 1, "말", 0, 4_000)
                    .apply { assignSpeaker("A") },
            ).id,
        )

        assertThatThrownBy {
            assignSegmentSpeaker(callerId, noteId, outsideSegment, SpeakerTarget.Participant(callerParticipantId))
        }
            .isInstanceOf(TranscriptSegmentNotFoundException::class.java)
    }

    @Test
    fun `다른 회의의 참여 기록은 붙일 수 없다`() {
        val other = fixtures.memberWithNote()
        val outsider = requireNotNull(
            participantRepository.saveAll(listOf(NoteParticipant.member(other.noteId, other.userId))).single().id,
        )

        assertThatThrownBy { assignSegmentSpeaker(callerId, noteId, firstA, SpeakerTarget.Participant(outsider)) }
            .isInstanceOf(ParticipantNotInNoteException::class.java)
    }

    /**
     * **참석자가 아니어도 고칠 수 있다.** 회의록을 정리하는 사람이 그 회의에 안 들어간
     * 경우가 흔하고, 고칠 자격을 참석 여부로 묶으면 그 사람이 아무것도 못 고친다.
     * 누가 고쳤는지는 `edited_by_user_id` 가 남긴다.
     */
    @Test
    fun `참석자가 아닌 멤버도 발화의 화자를 바꾼다`() {
        val outsider = requireNotNull(fixtures.addMember(workspaceFixture.workspace).id)

        val assigned = assignSegmentSpeaker(outsider, noteId, firstA, SpeakerTarget.Participant(callerParticipantId))

        assertThat(assigned.assignedParticipantId).isEqualTo(callerParticipantId)
    }

    /** 완화가 노트 접근 자체를 뚫지는 않는다. 워크스페이스 밖은 그대로 막힌다. */
    @Test
    fun `워크스페이스 멤버가 아니면 발화의 화자를 바꿀 수 없다`() {
        val stranger = requireNotNull(fixtures.user().id)

        assertThatThrownBy {
            assignSegmentSpeaker(stranger, noteId, firstA, SpeakerTarget.Participant(callerParticipantId))
        }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    /** 라벨 지정과 같은 규칙이다 — 참여자가 아닌 멤버를 고르면 참여자로도 등록된다. */
    @Test
    fun `참여자가 아닌 멤버를 발화에 붙이면 참여자로도 등록된다`() {
        val outsider = requireNotNull(fixtures.addMember(workspaceFixture.workspace).id)
        assertThat(participantRepository.findByNoteIdAndUserId(noteId, outsider)).isNull()

        val assigned = assignSegmentSpeaker(callerId, noteId, firstA, SpeakerTarget.User(outsider))

        val joined = requireNotNull(participantRepository.findByNoteIdAndUserId(noteId, outsider))
        assertThat(assigned.assignedParticipantId).isEqualTo(joined.id)
    }

    /** 자동 등록이 워크스페이스 경계를 뚫지는 않는다. */
    @Test
    fun `워크스페이스 멤버도 참여자도 아닌 계정은 발화에 못 붙인다`() {
        val stranger = requireNotNull(fixtures.user().id)

        assertThatThrownBy {
            assignSegmentSpeaker(callerId, noteId, firstA, SpeakerTarget.User(stranger))
        }.isInstanceOf(ParticipantNotInNoteException::class.java)

        assertThat(participantRepository.findByNoteIdAndUserId(noteId, stranger)).isNull()
    }
}
