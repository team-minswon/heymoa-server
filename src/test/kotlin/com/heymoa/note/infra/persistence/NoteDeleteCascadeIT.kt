package com.heymoa.note.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.infra.persistence.AnalysisJobEntity
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemEntity
import com.heymoa.analysis.infra.persistence.MeetingItemEvidenceEntity
import com.heymoa.analysis.infra.persistence.MeetingItemEvidenceJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemJpaRepository
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentChatStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.ToolApprovalStore
import com.heymoa.support.fixture.TranscriptGapStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.support.fixture.UserStore
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class NoteDeleteCascadeIT(
    private val noteStore: NoteStore,
    private val transcriptionSessionJpaRepository: TranscriptionSessionStore,
    private val transcriptSegmentJpaRepository: TranscriptSegmentStore,
    private val transcriptGapJpaRepository: TranscriptGapStore,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val meetingItemEvidenceJpaRepository: MeetingItemEvidenceJpaRepository,
    private val agentChatStore: AgentChatStore,
    private val toolApprovalStore: ToolApprovalStore,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val noteParticipantJpaRepository: NoteParticipantJpaRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val userStore: UserStore,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `노트를 지우면 전사 세션과 세그먼트·전사 공백, 분석 잡과 항목·근거, 참여자가 함께 사라진다`() {
        val workspace = fixtures.workspace()
        val note = fixtures.note(fixtures.project(workspace))
        val noteId = requireNotNull(note.id)

        val session = transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, null, Instant.parse("2026-08-01T00:00:00Z")),
        )
        val segment = transcriptSegmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), session.noteId, 1, "안녕하세요", 0, 1_000),
        )
        val gap = transcriptGapJpaRepository.saveAndFlush(
            TranscriptGap.create(requireNotNull(session.id), 1, TranscriptGap.Kind.TRIM, 0, 3_000),
        )
        val analysisJob = analysisJobJpaRepository.saveAndFlush(AnalysisJobEntity.create(noteId))
        val meetingItem = meetingItemJpaRepository.saveAndFlush(
            MeetingItemEntity.create(
                requireNotNull(analysisJob.id),
                noteId,
                MeetingItemKind.OVERVIEW,
                0,
                "결제 실패율이 올랐다",
            ),
        )
        val evidence = meetingItemEvidenceJpaRepository.saveAndFlush(
            MeetingItemEvidenceEntity.create(requireNotNull(meetingItem.id), requireNotNull(segment.id), 0),
        )
        val participantUser = userStore.saveAndFlush(
            User.create("참여자", "participant@example.com", null),
        )
        val participant = noteParticipantRepository.saveAll(
            listOf(NoteParticipant.member(noteId, requireNotNull(participantUser.id))),
        ).single()
        noteParticipantJpaRepository.flush()

        noteStore.delete(note)
        noteStore.flush()

        assertThat(noteStore.findById(noteId)).isEmpty
        assertThat(transcriptionSessionJpaRepository.findById(requireNotNull(session.id))).isEmpty
        assertThat(transcriptSegmentJpaRepository.findById(requireNotNull(segment.id))).isEmpty
        assertThat(transcriptGapJpaRepository.findById(requireNotNull(gap.id))).isEmpty
        assertThat(analysisJobJpaRepository.findById(requireNotNull(analysisJob.id))).isEmpty
        assertThat(meetingItemJpaRepository.findById(requireNotNull(meetingItem.id))).isEmpty
        assertThat(meetingItemEvidenceJpaRepository.findById(requireNotNull(evidence.id))).isEmpty
        assertThat(noteParticipantJpaRepository.findById(requireNotNull(participant.id))).isEmpty
    }

    @Test
    fun `노트를 지워도 그 노트를 범위로 쓰던 대화와 승인은 남는다`() {
        val fixture = fixtures.memberWithNote()
        val chat = fixtures.agentChat(fixture.userId, fixture.workspaceId, "대화")
        val chatId = requireNotNull(chat.id)
        val approvalId = "0HZX2K7M9Q4AZ"
        toolApprovalRepository.insertIfAbsent(
            ToolApproval.create(approvalId, chatId, null, fixture.userId, "notion.create_page", "회의록 페이지를 만듭니다", null),
        )

        val note = requireNotNull(noteStore.findById(fixture.noteId).orElse(null))
        noteStore.delete(note)
        noteStore.flush()

        assertThat(noteStore.findById(fixture.noteId)).isEmpty
        assertThat(agentChatStore.findById(chatId)).isPresent
        assertThat(toolApprovalStore.findById(approvalId)).isPresent
    }
}
