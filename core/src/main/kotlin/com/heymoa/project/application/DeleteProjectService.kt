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
        val project = projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)
            ?: throw ProjectNotFoundException()
        if (noteRepository.existsByProjectId(projectId)) {
            throw ProjectHasNotesException()
        }
        val chatCount = chats.deleteAllAboutProject(projectId, workspaceId)
        projectRepository.delete(project)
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
