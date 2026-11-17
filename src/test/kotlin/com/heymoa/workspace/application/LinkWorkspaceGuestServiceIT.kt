package com.heymoa.workspace.application

import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.AssignSegmentSpeakerService
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationTurn
import com.heymoa.diarization.domain.LabelAssignment
import com.heymoa.diarization.domain.SpeakerTarget
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Instant

class LinkWorkspaceGuestServiceIT(
    private val linkGuest: LinkWorkspaceGuestService,
    private val previewLink: PreviewWorkspaceGuestLinkService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val assignNoteSpeaker: AssignNoteSpeakerService,
    private val assignSegmentSpeaker: AssignSegmentSpeakerService,
    private val diarizationView: DiarizationViewHandler,
    private val participantHandler: NoteParticipantHandler,
    private val participantRepository: NoteParticipantRepository,
    private val guestQueryDao: WorkspaceGuestQueryDao,
    private val jobRepository: DiarizationJobRepository,
    private val turnRepository: DiarizationTurnRepository,
    private val segmentRepository: TranscriptSegmentRepository,
    private val sessionRepository: TranscriptionSessionRepository,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var admin: MemberWithNote
    private lateinit var targetUserId: String

    private companion object {
        const val GUEST_NAME = "박서준"
        const val TARGET_NAME = "한지원"
    }

    @BeforeEach
    fun prepare() {
        admin = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        targetUserId = requireNotNull(fixtures.addMember(admin.workspace, TARGET_NAME).id)
    }

    private fun mappedNote(title: String): String {
        val noteId = requireNotNull(fixtures.note(admin.project, title).id)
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
            ),
        )
        listOf("A" to 0L, "B" to 5_000L).forEachIndexed { index, (label, start) ->
            segmentRepository.save(
                TranscriptSegment.create(sessionId, noteId, index + 1L, "말", start, start + 4_000)
                    .apply { assignSpeaker(label) },
            )
        }
        participantRepository.saveAll(listOf(NoteParticipant.member(noteId, admin.userId)))
        return noteId
    }

    private fun addGuestTo(noteId: String, guestId: String? = null): Pair<String, String> {
        val result = createGuestParticipant(
            CreateNoteGuestParticipantCommand(admin.userId, noteId, GUEST_NAME),
        )
        val created = result.participants.single { it.participantId == result.participantId }
        return requireNotNull(created.guestId) to created.participantId
    }

    private fun attachGuest(noteId: String, guestId: String): String {
        val saved = participantRepository.saveAll(listOf(NoteParticipant.guest(noteId, guestId)))
        return requireNotNull(saved.single().id)
    }

    private fun addTargetTo(noteId: String): String =
        requireNotNull(participantRepository.saveAll(listOf(NoteParticipant.member(noteId, targetUserId))).single().id)

    private fun link() = linkGuest(admin.workspaceId, admin.userId, guestId, targetUserId)

    private fun preview() = previewLink(admin.workspaceId, admin.userId, guestId, targetUserId)

    private fun nameOf(noteId: String, participantId: String): String? =
        participantHandler.resolve(noteId).singleOrNull { it.participantId == participantId }?.name

    private fun speakerLabelOf(noteId: String, participantId: String): String? =
        diarizationView.of(noteId).speakers.singleOrNull { it.assignedParticipantId == participantId }?.label

    private fun speakerLabelsOf(noteId: String, participantId: String): List<String> =
        diarizationView.of(noteId).speakers
            .filter { it.assignedParticipantId == participantId }
            .map { it.label }
            .sorted()

    private lateinit var guestId: String

    @Test
    fun `화자에 안 붙은 임시 참여자를 이으면 참여 기록 id가 그대로이고 이름만 계정 이름이 된다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, participantId) = addGuestTo(noteId)
        guestId = createdGuestId

        val result = link()

        assertThat(result.changedNoteCount).isEqualTo(1)
        assertThat(nameOf(noteId, participantId)).isEqualTo(TARGET_NAME)
    }

    @Test
    fun `화자에 붙은 임시 참여자를 이어도 화자 연결이 안 풀린다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, participantId) = addGuestTo(noteId)
        guestId = createdGuestId
        assignNoteSpeaker(admin.userId, noteId, "B", LabelAssignment.To(SpeakerTarget.Participant(participantId)))

        link()

        assertThat(speakerLabelOf(noteId, participantId)).isEqualTo("B")
        assertThat(diarizationView.of(noteId).speakers.single { it.label == "B" }.assignedName)
            .isEqualTo(TARGET_NAME)
    }

    @Test
    fun `회의 여럿에 걸쳐 이어도 전부에서 화자 연결이 유지된다`() {
        val first = mappedNote("첫 회의")
        val (createdGuestId, firstParticipantId) = addGuestTo(first)
        guestId = createdGuestId
        val second = mappedNote("둘째 회의")
        val secondParticipantId = attachGuest(second, guestId)
        assignNoteSpeaker(admin.userId, first, "A", LabelAssignment.To(SpeakerTarget.Participant(firstParticipantId)))
        assignNoteSpeaker(admin.userId, second, "B", LabelAssignment.To(SpeakerTarget.Participant(secondParticipantId)))

        val result = link()

        assertThat(result.changedNoteCount).isEqualTo(2)
        assertThat(speakerLabelOf(first, firstParticipantId)).isEqualTo("A")
        assertThat(speakerLabelOf(second, secondParticipantId)).isEqualTo("B")
    }

    @Test
    fun `계정 참여 기록이 이미 있고 화자에 안 붙은 회의는 병합되어 성공한다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, guestParticipantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val accountParticipantId = addTargetTo(noteId)

        val result = link()

        assertThat(result.changedNoteCount).isEqualTo(1)
        val participants = participantHandler.resolve(noteId)
        assertThat(participants.map { it.participantId }).contains(accountParticipantId)
        assertThat(participants.map { it.participantId }).doesNotContain(guestParticipantId)
        assertThat(participants.count { it.userId == targetUserId }).isEqualTo(1)
    }

    @Test
    fun `임시 쪽에만 화자가 붙어 있으면 임시 기록이 남아 화자가 산다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, guestParticipantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val accountParticipantId = addTargetTo(noteId)
        assignNoteSpeaker(admin.userId, noteId, "B", LabelAssignment.To(SpeakerTarget.Participant(guestParticipantId)))

        link()

        assertThat(speakerLabelOf(noteId, guestParticipantId)).isEqualTo("B")
        val participants = participantHandler.resolve(noteId)
        assertThat(participants.map { it.participantId }).doesNotContain(accountParticipantId)
        assertThat(participants.count { it.userId == targetUserId }).isEqualTo(1)
    }

    @Test
    fun `계정이 다른 화자에 이미 붙은 회의도 양쪽 화자를 들고 합쳐진다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, guestParticipantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val accountParticipantId = addTargetTo(noteId)
        assignNoteSpeaker(admin.userId, noteId, "B", LabelAssignment.To(SpeakerTarget.Participant(guestParticipantId)))
        assignNoteSpeaker(
            admin.userId,
            noteId,
            "A",
            LabelAssignment.To(SpeakerTarget.Participant(accountParticipantId)),
        )

        val result = link()

        assertThat(result.changedNoteCount).isEqualTo(1)
        assertThat(speakerLabelsOf(noteId, guestParticipantId)).containsExactly("A", "B")
        assertThat(nameOf(noteId, guestParticipantId)).isEqualTo(TARGET_NAME)
        val participants = participantHandler.resolve(noteId)
        assertThat(participants.map { it.participantId }).doesNotContain(accountParticipantId)
        assertThat(participants.count { it.userId == targetUserId }).isEqualTo(1)
    }

    @Test
    fun `양쪽에 화자가 붙어 있어도 임시 참여자가 사라진다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, guestParticipantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val accountParticipantId = addTargetTo(noteId)
        assignNoteSpeaker(admin.userId, noteId, "B", LabelAssignment.To(SpeakerTarget.Participant(guestParticipantId)))
        assignNoteSpeaker(
            admin.userId,
            noteId,
            "A",
            LabelAssignment.To(SpeakerTarget.Participant(accountParticipantId)),
        )

        link()

        assertThat(guestQueryDao.findAllByWorkspaceId(admin.workspaceId)).isEmpty()
    }

    @Test
    fun `양쪽에 화자가 붙은 회의와 안 붙은 회의가 섞여도 전부 성공한다`() {
        val merged = mappedNote("합칠 회의")
        val (createdGuestId, mergedParticipantId) = addGuestTo(merged)
        guestId = createdGuestId
        val mergedAccountId = addTargetTo(merged)
        assignNoteSpeaker(admin.userId, merged, "B", LabelAssignment.To(SpeakerTarget.Participant(mergedParticipantId)))
        assignNoteSpeaker(admin.userId, merged, "A", LabelAssignment.To(SpeakerTarget.Participant(mergedAccountId)))

        val clean = mappedNote("멀쩡한 회의")
        val cleanParticipantId = attachGuest(clean, guestId)
        assignNoteSpeaker(admin.userId, clean, "A", LabelAssignment.To(SpeakerTarget.Participant(cleanParticipantId)))

        val result = link()

        assertThat(result.changedNoteCount).isEqualTo(2)
        assertThat(speakerLabelsOf(merged, mergedParticipantId)).containsExactly("A", "B")
        assertThat(speakerLabelOf(clean, cleanParticipantId)).isEqualTo("A")
        assertThat(nameOf(clean, cleanParticipantId)).isEqualTo(TARGET_NAME)
    }

    @Test
    fun `사라지는 기록의 발화 단위 지정도 함께 옮겨진다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, guestParticipantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val accountParticipantId = addTargetTo(noteId)
        assignNoteSpeaker(admin.userId, noteId, "B", LabelAssignment.To(SpeakerTarget.Participant(guestParticipantId)))
        val segmentId = transcriptQueryDao.findAllByNoteId(noteId).first().segmentId
        assignSegmentSpeaker(admin.userId, noteId, segmentId, SpeakerTarget.Participant(accountParticipantId))

        link()

        val moved = transcriptQueryDao.findAllByNoteId(noteId)
            .single { it.segmentId == segmentId }
            .assignedParticipantId
        assertThat(moved).isEqualTo(guestParticipantId)
    }

    @Test
    fun `미리보기를 여러 번 불러도 아무것도 안 바뀌고 실제 결과와 같다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, participantId) = addGuestTo(noteId)
        guestId = createdGuestId
        assignNoteSpeaker(admin.userId, noteId, "B", LabelAssignment.To(SpeakerTarget.Participant(participantId)))

        val first = preview()
        val second = preview()

        assertThat(first).isEqualTo(second)
        assertThat(nameOf(noteId, participantId)).isEqualTo(GUEST_NAME)
        assertThat(guestQueryDao.findAllByWorkspaceId(admin.workspaceId)).hasSize(1)

        val executed = link()

        assertThat(executed.changedNoteCount).isEqualTo(first.changedNoteCount)
        assertThat(executed.changedNotes).isEqualTo(first.changedNotes)
    }

    @Test
    fun `전부 성공하면 임시 참여자가 사라지고 두 번째 실행은 거부된다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, _) = addGuestTo(noteId)
        guestId = createdGuestId

        link()

        assertThat(guestQueryDao.findAllByWorkspaceId(admin.workspaceId)).isEmpty()
        assertThatThrownBy { link() }.isInstanceOf(WorkspaceGuestNotFoundException::class.java)
    }

    @Test
    fun `ADMIN이 아니면 이을 수 없다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, participantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val member = requireNotNull(fixtures.addMember(admin.workspace, "일반").id)

        assertThatThrownBy { linkGuest(admin.workspaceId, member, guestId, targetUserId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)

        assertThat(nameOf(noteId, participantId)).isEqualTo(GUEST_NAME)
    }

    @Test
    fun `워크스페이스 멤버가 아닌 계정과는 이을 수 없다`() {
        val noteId = mappedNote("회의")
        val (createdGuestId, participantId) = addGuestTo(noteId)
        guestId = createdGuestId
        val outsider = requireNotNull(fixtures.user("남").id)

        assertThatThrownBy { linkGuest(admin.workspaceId, admin.userId, guestId, outsider) }
            .isInstanceOf(WorkspaceMemberNotFoundException::class.java)

        assertThat(nameOf(noteId, participantId)).isEqualTo(GUEST_NAME)
    }
}
