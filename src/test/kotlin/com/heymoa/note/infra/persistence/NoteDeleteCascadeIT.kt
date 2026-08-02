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
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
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
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val noteSharedChatMessageJpaRepository: NoteSharedChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val noteParticipantJpaRepository: NoteParticipantJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `노트를 지우면 전사 세션과 세그먼트, 분석 잡, 공유 챗과 메시지, 승인 행, 참여자가 함께 사라진다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val workspaceId = requireNotNull(workspace.id)
        val project = projectJpaRepository.saveAndFlush(Project.create(workspaceId, "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        val noteId = requireNotNull(note.id)

        val session = transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z")),
        )
        val segment = transcriptSegmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), 1, "안녕하세요", 0, 1_000),
        )
        val analysisJob = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))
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
        assertThat(noteSharedChatJpaRepository.findById(requireNotNull(sharedChat.id))).isEmpty
        assertThat(noteSharedChatMessageJpaRepository.findById(requireNotNull(sharedMessage.id))).isEmpty
        assertThat(toolApprovalJpaRepository.findById(approvalId)).isEmpty
        assertThat(noteParticipantJpaRepository.findById(requireNotNull(participant.id))).isEmpty
    }
}
