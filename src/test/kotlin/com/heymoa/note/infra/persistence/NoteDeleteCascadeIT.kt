package com.heymoa.note.infra.persistence

import com.heymoa.agentchat.application.ToolApprovalRepository
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.agentchat.domain.NoteSharedChatMessage
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.MeetingItem
import com.heymoa.analysis.domain.MeetingItemEvidence
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemEvidenceJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemJpaRepository
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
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
 */
class NoteDeleteCascadeIT(
    private val noteJpaRepository: NoteJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val meetingItemEvidenceJpaRepository: MeetingItemEvidenceJpaRepository,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val noteSharedChatMessageJpaRepository: NoteSharedChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val noteParticipantJpaRepository: NoteParticipantJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `노트를 지우면 전사 세션과 세그먼트, 분석 잡과 항목·근거, 공유 챗과 메시지, 승인 행, 참여자가 함께 사라진다`() {
        // 공유 챗과 유저가 workspaceId를 받으므로 워크스페이스를 따로 잡는다.
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val note = fixtures.note(fixtures.project(workspace))
        val noteId = requireNotNull(note.id)

        val session = transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z")),
        )
        val segment = transcriptSegmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), 1, "안녕하세요", 0, 1_000),
        )
        val analysisJob = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))
        // V23의 두 테이블. 항목은 노트와 잡 둘 다에서 CASCADE가 닿고, 근거는 항목과 세그먼트 둘
        // 다에서 닿는다 — 어느 경로든 노트 삭제 한 번으로 사라져야 한다.
        val meetingItem = meetingItemJpaRepository.saveAndFlush(
            MeetingItem.create(
                requireNotNull(analysisJob.id),
                noteId,
                MeetingItemKind.OVERVIEW,
                0,
                "결제 실패율이 올랐다",
            ),
        )
        val evidence = meetingItemEvidenceJpaRepository.saveAndFlush(
            MeetingItemEvidence.create(requireNotNull(meetingItem.id), requireNotNull(segment.id), 0),
        )
        val sharedChat = noteSharedChatJpaRepository.saveAndFlush(NoteSharedChat.create(noteId, workspaceId))
        val sharedMessage = noteSharedChatMessageJpaRepository.saveAndFlush(
            // USER는 authorUserId가 필수라 유저를 하나 더 만들어야 한다. CASCADE만 보는 테스트라
            // 작성자가 없어도 되는 ASSISTANT를 쓴다.
            NoteSharedChatMessage.create(
                requireNotNull(sharedChat.id),
                NoteSharedChatMessageRole.ASSISTANT,
                null,
                "요약입니다",
            ),
        )

        // 승인 행은 chat_id가 다형 참조라 그 경로로는 못 오지만, V18이 note_id FK를 따로 걸어
        // CASCADE가 닿는다. insertIfAbsent가 채팅에서 note_id를 채우는지도 함께 본다.
        val requester = userJpaRepository.saveAndFlush(User("요청자", "requester@example.com", null, workspaceId))
        // 감사 필드를 persist 시점에만 채우므로 merge가 되는 save 대신 실제 등록 경로를 쓴다.
        val approvalId = "0HZX2K7M9Q4AZ"
        toolApprovalRepository.insertIfAbsent(
            ToolApproval.create(
                approvalId,
                requireNotNull(sharedChat.id),
                requireNotNull(requester.id),
                "notion.create_page",
                "회의록 페이지를 만듭니다",
            ),
        )

        val participantUser = userJpaRepository.saveAndFlush(
            User("참여자", "participant@example.com", null, workspaceId),
        )
        val participant = noteParticipantJpaRepository.saveAndFlush(
            NoteParticipant.of(noteId, requireNotNull(participantUser.id)),
        )

        noteJpaRepository.delete(note)
        noteJpaRepository.flush()

        assertThat(noteJpaRepository.findById(noteId)).isEmpty
        assertThat(transcriptionSessionJpaRepository.findById(requireNotNull(session.id))).isEmpty
        assertThat(transcriptSegmentJpaRepository.findById(requireNotNull(segment.id))).isEmpty
        assertThat(analysisJobJpaRepository.findById(requireNotNull(analysisJob.id))).isEmpty
        assertThat(meetingItemJpaRepository.findById(requireNotNull(meetingItem.id))).isEmpty
        assertThat(meetingItemEvidenceJpaRepository.findById(requireNotNull(evidence.id))).isEmpty
        assertThat(noteSharedChatJpaRepository.findById(requireNotNull(sharedChat.id))).isEmpty
        assertThat(noteSharedChatMessageJpaRepository.findById(requireNotNull(sharedMessage.id))).isEmpty
        assertThat(toolApprovalJpaRepository.findById(approvalId)).isEmpty
        assertThat(noteParticipantJpaRepository.findById(requireNotNull(participant.id))).isEmpty
    }
}
