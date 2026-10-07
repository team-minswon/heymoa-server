package com.heymoa.note.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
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
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.NoteStore
import com.heymoa.support.fixture.TranscriptGapStore
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

/**
 * V18이 건 `ON DELETE CASCADE`가 실제로 2단까지 내려가는지 본다.
 *
 * 이 테스트가 없으면 마이그레이션에서 FK 하나를 빠뜨려도 아무도 못 잡는다 — 노트 삭제가
 * 프로덕션에서 FK 위반으로 500을 내거나, 더 나쁘게는 자식 행만 남는다.
 *
 * ★ **채팅은 이제 이 사슬에 없다.** V30이 `agent_chats.note_id`를 걷어 회의록 참조를 끊었다 —
 * 대화가 회의를 가로지르는 것이 이 프로젝트의 요점이라, 회의록을 지웠다고 그것을 언급한
 * 대화까지 사라지면 그 말이 성립하지 않는다. 아래 둘째 테스트가 그 **끊김**을 지킨다.
 */
class NoteDeleteCascadeIT(
    private val noteStore: NoteStore,
    private val transcriptionSessionJpaRepository: TranscriptionSessionStore,
    private val transcriptSegmentJpaRepository: TranscriptSegmentStore,
    private val transcriptGapJpaRepository: TranscriptGapStore,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val meetingItemEvidenceJpaRepository: MeetingItemEvidenceJpaRepository,
    private val agentChatJpaRepository: AgentChatJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val noteParticipantJpaRepository: NoteParticipantJpaRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val userJpaRepository: UserJpaRepository,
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
        // V23의 두 테이블. 항목은 노트와 잡 둘 다에서 CASCADE가 닿고, 근거는 항목과 세그먼트 둘
        // 다에서 닿는다 — 어느 경로든 노트 삭제 한 번으로 사라져야 한다.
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
        val participantUser = userJpaRepository.saveAndFlush(
            User("참여자", "participant@example.com", null),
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

    /**
     * ★ **끊는 것이 목적이다.** 대화가 회의를 가로지른다는 말이 성립하려면, 범위로 언급한
     * 회의록이 사라져도 대화는 남아야 한다. 죽은 id는 조회 시 재검증이 `unavailable`로 표시한다.
     */
    @Test
    fun `노트를 지워도 그 노트를 범위로 쓰던 대화와 승인은 남는다`() {
        val fixture = fixtures.memberWithNote()
        val chat = fixtures.agentChat(fixture.userId, fixture.workspaceId, "대화")
        val chatId = requireNotNull(chat.id)
        val approvalId = "0HZX2K7M9Q4AZ"
        // 감사 필드를 persist 시점에만 채우므로 merge가 되는 save 대신 실제 등록 경로를 쓴다.
        toolApprovalRepository.insertIfAbsent(
            ToolApproval.create(approvalId, chatId, null, fixture.userId, "notion.create_page", "회의록 페이지를 만듭니다", null),
        )

        val note = requireNotNull(noteStore.findById(fixture.noteId).orElse(null))
        noteStore.delete(note)
        noteStore.flush()

        assertThat(noteStore.findById(fixture.noteId)).isEmpty
        assertThat(agentChatJpaRepository.findById(chatId)).isPresent
        assertThat(toolApprovalJpaRepository.findById(approvalId)).isPresent
    }

    /** V30이 건 진짜 FK. 승인이 이제 노트가 아니라 **대화**에 매달린다. */
    @Test
    fun `대화를 지우면 승인도 함께 사라진다`() {
        val fixture = fixtures.memberWithNote()
        val chat = fixtures.agentChat(fixture.userId, fixture.workspaceId, "대화")
        val chatId = requireNotNull(chat.id)
        val approvalId = "0HZX2K7M9Q4B0"
        toolApprovalRepository.insertIfAbsent(
            ToolApproval.create(approvalId, chatId, null, fixture.userId, "notion.create_page", "회의록 페이지를 만듭니다", null),
        )

        agentChatJpaRepository.deleteById(chatId)
        agentChatJpaRepository.flush()

        assertThat(toolApprovalJpaRepository.findById(approvalId)).isEmpty
    }
}
