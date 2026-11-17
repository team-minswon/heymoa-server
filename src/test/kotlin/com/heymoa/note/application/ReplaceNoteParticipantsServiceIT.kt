package com.heymoa.note.application

import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.application.dto.ReplaceNoteParticipantsCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import java.time.Instant

class ReplaceNoteParticipantsServiceIT(
    private val replaceParticipants: ReplaceNoteParticipantsService,
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val diarizationView: DiarizationViewHandler,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val participantRepository: NoteParticipantRepository,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val removeWorkspaceMember: RemoveWorkspaceMemberService,
    private val participantHandler: NoteParticipantHandler,
    private val fixtures: Fixtures,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private lateinit var fixture: com.heymoa.support.fixture.MemberWithNote
    private lateinit var noteId: String
    private lateinit var callerId: String
    private lateinit var secondId: String
    private lateinit var thirdId: String

    @BeforeEach
    fun prepare() {
        fixture = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        noteId = fixture.noteId
        callerId = fixture.userId
        secondId = requireNotNull(fixtures.addMember(fixture.workspace, "둘").id)
        thirdId = requireNotNull(fixtures.addMember(fixture.workspace, "셋").id)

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
            listOf(NoteParticipant.member(noteId, callerId), NoteParticipant.member(noteId, secondId)),
        )
        assignNoteSpeaker(callerId, noteId, "A", LabelAssignment.To(SpeakerTarget.User(callerId)))
        assignNoteSpeaker(callerId, noteId, "B", LabelAssignment.To(SpeakerTarget.User(secondId)))
        assignNoteSpeaker(callerId, noteId, "C", LabelAssignment.NotAnAttendee)
    }

    private fun speakers(): Map<String, NoteTranscript.Diarization.Speaker> =
        diarizationView.of(noteId).speakers.associateBy { it.label }

    private fun assignedUserOf(label: String): String? {
        val participantId = speakers().getValue(label).assignedParticipantId ?: return null
        return participantHandler.resolve(noteId)
            .firstOrNull { it.participantId == participantId }
            ?.userId
    }

    private fun replaceWith(vararg userIds: String) =
        replaceParticipants(ReplaceNoteParticipantsCommand(callerId, noteId, userIds.toList()))

    @Test
    fun `나간 사람을 그대로 두고 다른 멤버를 더할 수 있다`() {
        removeWorkspaceMember(fixture.workspaceId, callerId, secondId)

        replaceParticipants(
            ReplaceNoteParticipantsCommand(callerId, noteId, listOf(callerId, secondId, thirdId)),
        )

        val participants = participantHandler.resolve(noteId)
        assertThat(participants.mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, secondId, thirdId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
    }

    @Test
    fun `나간 사람을 뺄 수 있다`() {
        removeWorkspaceMember(fixture.workspaceId, callerId, secondId)

        replaceParticipants(ReplaceNoteParticipantsCommand(callerId, noteId, listOf(callerId)))

        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactly(callerId)
    }

    @Test
    fun `참여자가 아니었던 사람은 나간 뒤에도 붙일 수 없다`() {
        removeWorkspaceMember(fixture.workspaceId, callerId, thirdId)

        assertThatThrownBy {
            replaceParticipants(
                ReplaceNoteParticipantsCommand(callerId, noteId, listOf(callerId, thirdId)),
            )
        }.isInstanceOf(NotWorkspaceMemberException::class.java)
    }

    @Test
    fun `참여자를 한 명 추가해도 기존 화자 매핑이 그대로 남는다`() {
        replaceWith(callerId, secondId, thirdId)

        val speakers = speakers()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
        assertThat(speakers.getValue("B").assignedName).isEqualTo("둘")
        assertThat(speakers.values).allMatch { it.confirmed }
    }

    @Test
    fun `참여자 목록을 그대로 다시 저장해도 매핑이 남는다`() {
        replaceWith(secondId, callerId)

        val speakers = speakers()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
    }

    @Test
    fun `화자에 연결된 참여자를 빼면 그 화자만 풀리고 나머지는 남는다`() {
        replaceWith(callerId)

        val speakers = speakers()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(assignedUserOf("B")).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
    }

    @Test
    fun `한 명을 빼고 한 명을 넣어도 남는 사람의 매핑은 살아남는다`() {
        replaceWith(callerId, thirdId)

        val speakers = speakers()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(speakers.getValue("A").assignedName).isEqualTo(fixture.user.name)
        assertThat(assignedUserOf("B")).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
        assertThat(speakers.getValue("C").confirmed).isTrue()
    }

    @Test
    fun `추가한 참여자를 곧바로 화자에 연결할 수 있다`() {
        replaceWith(callerId, secondId, thirdId)

        assignNoteSpeaker(callerId, noteId, "C", LabelAssignment.To(SpeakerTarget.User(thirdId)))

        val speakers = speakers()
        assertThat(assignedUserOf("C")).isEqualTo(thirdId)
        assertThat(speakers.getValue("C").assignedName).isEqualTo("셋")
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
    }

    @Test
    fun `뺐다가 다시 넣은 사람의 옛 매핑은 돌아오지 않는다`() {
        replaceWith(callerId)
        replaceWith(callerId, secondId)

        val speakers = speakers()
        assertThat(assignedUserOf("B")).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
    }

    @Test
    fun `참석자 아님으로 확정한 화자는 참여자를 전원 빼도 남는다`() {
        replaceWith()

        val speakers = speakers()
        assertThat(speakers.getValue("C").confirmed).isTrue()
        assertThat(assignedUserOf("C")).isNull()
        assertThat(speakers.getValue("A").confirmed).isFalse()
        assertThat(speakers.getValue("B").confirmed).isFalse()
    }

    private fun addGuest(displayName: String): String {
        val participants =
            createGuestParticipant(CreateNoteGuestParticipantCommand(callerId, noteId, displayName)).participants
        return requireNotNull(participants.single { it.name == displayName }.guestId)
    }

    @Test
    fun `계정 참여자를 더하거나 빼도 임시 참여자는 남는다`() {
        val guestId = addGuest("박서준")

        replaceWith(callerId, thirdId)

        val participants = participantHandler.resolve(noteId)
        assertThat(participants.mapNotNull { it.guestId }).containsExactly(guestId)
        assertThat(participants.mapNotNull { it.userId }).containsExactlyInAnyOrder(callerId, thirdId)
    }

    @Test
    fun `참여자를 전원 빼도 임시 참여자는 남는다`() {
        val guestId = addGuest("박서준")

        replaceWith()

        val participants = participantHandler.resolve(noteId)
        assertThat(participants.mapNotNull { it.guestId }).containsExactly(guestId)
        assertThat(participants.mapNotNull { it.userId }).isEmpty()
    }

    @Test
    fun `임시 참여자가 있어도 계정 참여자의 화자 매핑은 그대로다`() {
        addGuest("박서준")

        replaceWith(callerId, secondId, thirdId)

        val speakers = speakers()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
        assertThat(speakers.getValue("C").confirmed).isTrue()
    }

    private fun replaceSeen(seen: List<String>, vararg userIds: String) = replaceParticipants(
        ReplaceNoteParticipantsCommand(callerId, noteId, userIds.toList(), expectedUserIds = seen),
    )

    @Test
    fun `본 목록이 그 사이 바뀌었으면 저장하지 않고 충돌을 알린다`() {
        replaceWith(callerId, secondId, thirdId)

        assertThatThrownBy { replaceSeen(listOf(callerId, secondId), callerId) }
            .isInstanceOf(NoteParticipantsConflictException::class.java)

        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, secondId, thirdId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
    }

    @Test
    fun `본 목록이 지금과 같으면 그대로 바꾼다`() {
        replaceSeen(listOf(secondId, callerId), callerId, thirdId)

        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, thirdId)
    }

    @Test
    fun `앞 요청이 잠금을 쥔 동안 줄 선 요청은 앞 요청의 변경을 보고 충돌한다`() {
        val seen = listOf(callerId, secondId)
        var laterFailure: Throwable? = null

        commitBehind(
            transactionManager,
            held = { replaceSeen(seen, callerId, secondId, thirdId) },
            blocked = { laterFailure = runCatching { replaceSeen(seen, callerId) }.exceptionOrNull() },
        )

        assertThat(laterFailure).isInstanceOf(NoteParticipantsConflictException::class.java)
        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, secondId, thirdId)
    }

    @Test
    fun `같은 교체를 다시 보내면 충돌하지 않는다`() {
        replaceSeen(listOf(callerId, secondId), callerId, thirdId)

        replaceSeen(listOf(callerId, secondId), callerId, thirdId)

        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, thirdId)
    }
}
