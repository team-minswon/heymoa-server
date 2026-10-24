package com.heymoa.project.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.shared.application.AgentChatPurgePort
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class DeleteProjectService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val projectRepository: ProjectRepository,
    private val noteRepository: NoteRepository,
    private val outbox: OutboxEventRepository,
    private val chats: AgentChatPurgePort,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, projectId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        // 노트 생성이 같은 행을 FOR SHARE 로 읽는다. 잠근 뒤에 노트를 세야 커밋 전 노트를 놓치지 않는다(APP-1389)
        val project = projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        if (noteRepository.existsByProjectId(projectId)) {
            throw ProjectHasNotesException()
        }
        // 범위가 이 프로젝트뿐인 대화는 노트 삭제처럼 대화를 지우는 하나의 길로 지운다(APP-1420)
        val chatCount = chats.deleteAllAboutProject(projectId, workspaceId)
        projectRepository.delete(project)
        // ai 의 프로젝트 지식 색인도 지운다(PRO-69, docs `contracts/server-ai.md`)
        val now = clock.instant()
        outbox.save(
            OutboxEvent.of(
                eventType = AiDeletionOutboxEvent.PROJECT_DELETED.name,
                aggregateId = projectId,
                payload = mapOf("projectId" to projectId, "deletedAt" to now.toString()),
                now = now,
            ),
        )
        log.info(
            "프로젝트 삭제 완료: userId={}, workspaceId={}, projectId={}, chatCount={}",
            userId,
            workspaceId,
            projectId,
            chatCount,
        )
    }
}
