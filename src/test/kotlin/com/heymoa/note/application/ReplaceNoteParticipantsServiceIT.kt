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

    /**
     * 화자 셋이 붙은 회의. 참여자는 둘이고 A·B 에 이름이 붙어 있다.
     * C 는 「참석자 중에 없다」로 확정한 자리다 (`participant_id IS NULL`).
     */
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

    /**
     * **화자에 붙은 사람을 계정으로 되짚는다.** 응답이 참여 기록만 말하게 되면서(APP-496)
     * 계정 식별자를 직접 안 준다. 이 테스트들이 확인하려는 것은 「그 사람이 그대로인가」라
     * 한 단계를 거쳐 같은 질문을 유지한다.
     */
    private fun assignedUserOf(label: String): String? {
        val participantId = speakers().getValue(label).assignedParticipantId ?: return null
        return participantHandler.resolve(noteId)
            .firstOrNull { it.participantId == participantId }
            ?.userId
    }

    private fun replaceWith(vararg userIds: String) =
        replaceParticipants(ReplaceNoteParticipantsCommand(callerId, noteId, userIds.toList()))

    // ── 워크스페이스를 떠난 참여자 ────────────────────────────────────────────
    //
    // 멤버를 내보내도 **참여 기록은 남는다.** 그 회의록은 그 사람이 실제로 참여한 기록이고,
    // 전사의 화자 연결이 그 위에 서 있다. 그래서 그 뒤로도 참여자를 고칠 수 있어야 한다.

    /**
     * **전체 교체라 남길 사람도 요청에 실어야 한다.** 「현재 멤버」만 통과시키면 나간 사람이
     * 낀 회의록은 참여자를 **아무것도 못 고친다** — 다른 멤버 하나 추가하는 저장까지 거절된다.
     */
    @Test
    fun `나간 사람을 그대로 두고 다른 멤버를 더할 수 있다`() {
        removeWorkspaceMember(fixture.workspaceId, callerId, secondId)

        replaceParticipants(
            ReplaceNoteParticipantsCommand(callerId, noteId, listOf(callerId, secondId, thirdId)),
        )

        val participants = participantHandler.resolve(noteId)
        assertThat(participants.mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, secondId, thirdId)
        // 나간 사람의 화자 연결도 그대로다
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
    }

    /** 뺄 수는 있어야 한다 — 그것이 이 기능을 연 이유다. */
    @Test
    fun `나간 사람을 뺄 수 있다`() {
        removeWorkspaceMember(fixture.workspaceId, callerId, secondId)

        replaceParticipants(ReplaceNoteParticipantsCommand(callerId, noteId, listOf(callerId)))

        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactly(callerId)
    }

    /**
     * **참여자가 아니었으면 여전히 못 붙인다.** 열린 것은 「이미 이 회의의 참여자」뿐이고
     * 「워크스페이스를 떠난 사람 아무나」가 아니다.
     */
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

    /**
     * **삭제와 삽입이 한 요청에 같이 있는 경우.** 전체 교체 시절 `flush()` 로 순서를 강제해야
     * 했던 자리이고(Hibernate 가 INSERT 를 DELETE 보다 먼저 낸다), 차집합으로 바꾼 뒤
     * `uk_note_participants_note_user` 와 부딪히지 않는지 확인하는 것도 여기다.
     */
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

    /** 추가된 사람의 참여 기록 행이 실제로 쓸 수 있는 상태인지 — id 가 FK 로 풀려야 한다. */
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

    /**
     * 뺀 순간 CASCADE 가 지운 것이라 다시 넣어도 돌아오지 않는다. **이게 맞는 동작이다** —
     * 되살리려면 「누가 어느 화자였나」를 따로 보관해야 하는데, 그건 이 표의 책임이 아니다.
     */
    @Test
    fun `뺐다가 다시 넣은 사람의 옛 매핑은 돌아오지 않는다`() {
        replaceWith(callerId)
        replaceWith(callerId, secondId)

        val speakers = speakers()
        assertThat(assignedUserOf("B")).isNull()
        assertThat(speakers.getValue("B").confirmed).isFalse()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
    }

    /** `participant_id IS NULL` 은 사람이 확정한 답이라 참여자를 어떻게 바꿔도 지워지면 안 된다. */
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

    /**
     * **계정 참여자 전체 교체가 임시 참여자를 안 건드린다** (APP-490).
     *
     * 이 요청이 뜻을 좁힌 것이 여기서 드러난다. 한 요청에 섞였다면 요청 목록에 없는 임시
     * 참여자가 매번 `removed` 로 잡혀, 멤버를 하나 바꿀 때마다 조용히 지워졌을 것이다.
     */
    @Test
    fun `계정 참여자를 더하거나 빼도 임시 참여자는 남는다`() {
        val guestId = addGuest("박서준")

        replaceWith(callerId, thirdId)

        val participants = participantHandler.resolve(noteId)
        assertThat(participants.mapNotNull { it.guestId }).containsExactly(guestId)
        assertThat(participants.mapNotNull { it.userId }).containsExactlyInAnyOrder(callerId, thirdId)
    }

    /** 「전원 빼기」는 계정 참여자에만 걸린다. 임시 참여자를 빼는 것은 다른 엔드포인트다. */
    @Test
    fun `참여자를 전원 빼도 임시 참여자는 남는다`() {
        val guestId = addGuest("박서준")

        replaceWith()

        val participants = participantHandler.resolve(noteId)
        assertThat(participants.mapNotNull { it.guestId }).containsExactly(guestId)
        assertThat(participants.mapNotNull { it.userId }).isEmpty()
    }

    /**
     * 임시 참여자에 **붙은 화자 연결**이 살아남는지는 여기서 못 지킨다 —
     * `AssignNoteSpeakerService`가 아직 계정 식별자로 대상을 받아 임시 참여자를 가리킬 수 없다.
     * 그 검증은 계약이 참여 기록 식별자로 바뀌는 APP-491 에서 붙는다.
     */
    @Test
    fun `임시 참여자가 있어도 계정 참여자의 화자 매핑은 그대로다`() {
        addGuest("박서준")

        replaceWith(callerId, secondId, thirdId)

        val speakers = speakers()
        assertThat(assignedUserOf("A")).isEqualTo(callerId)
        assertThat(assignedUserOf("B")).isEqualTo(secondId)
        assertThat(speakers.getValue("C").confirmed).isTrue()
    }

    // ── 본 목록이 그 사이 바뀌었을 때 (APP-777) ────────────────────────────────────
    //
    // 전체 교체라 요청에 실린 목록이 곧 결과다. 그 목록을 만든 화면이 낡았으면 남이 방금 넣은
    // 사람이 빠지고, 그 사람의 화자 연결이 `ON DELETE CASCADE` 로 같이 사라진다. 그래서 요청이
    // 「무엇을 보고 고쳤는지」를 싣게 하고, 지금과 다르면 저장하지 않는다.

    private fun replaceSeen(seen: List<String>, vararg userIds: String) = replaceParticipants(
        ReplaceNoteParticipantsCommand(callerId, noteId, userIds.toList(), expectedUserIds = seen),
    )

    @Test
    fun `본 목록이 그 사이 바뀌었으면 저장하지 않고 충돌을 알린다`() {
        // 남이 셋을 넣었다. 나는 그 전 화면(caller, 둘)을 보고 둘을 빼려 한다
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

    /**
     * **두 요청이 노트 잠금에서 겹치는 경우.** 비교를 잠그기 전에 하면 둘 다 같은 옛 목록을 보고
     * 통과한다. 뒤 요청이 앞 요청의 커밋 **뒤에** 판정해야 한다 — 비교를 빼거나 잠금 밖으로
     * 옮기면 뒤 요청이 셋을 지워 이 검사가 빨개진다.
     */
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

    /** 응답을 잃고 같은 본문을 다시 보낸 경우다. 결과가 지금과 같으면 덮을 것이 없다. */
    @Test
    fun `같은 교체를 다시 보내면 충돌하지 않는다`() {
        replaceSeen(listOf(callerId, secondId), callerId, thirdId)

        replaceSeen(listOf(callerId, secondId), callerId, thirdId)

        assertThat(participantHandler.resolve(noteId).mapNotNull { it.userId })
            .containsExactlyInAnyOrder(callerId, thirdId)
    }
}
