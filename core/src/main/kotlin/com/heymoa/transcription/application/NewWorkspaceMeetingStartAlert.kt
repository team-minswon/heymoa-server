package com.heymoa.transcription.application

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.infra.NewWorkspaceAlertProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class NewWorkspaceMeetingStartAlert(
    private val properties: NewWorkspaceAlertProperties,
    private val projectReader: ProjectReader,
    private val workspaceRepository: WorkspaceRepository,
    private val userRepository: UserRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(userId: String, noteId: String, projectId: String) {
        if (!properties.enabled || userId in properties.excludeUserIds) return
        try {
            val workspaceId = projectReader.findById(projectId)?.workspaceId ?: return
            val createdAt = workspaceRepository.findById(workspaceId)?.createdAt ?: return
            val age = Duration.between(createdAt, clock.instant())
            if (age >= properties.window) return
            log.info(
                "신규 워크스페이스 회의 시작: userId={}, userName={}, workspaceId={}, noteId={}, workspaceAgeDays={}",
                userId,
                userRepository.findById(userId)?.name?.replace(WHITESPACE, " "),
                workspaceId,
                noteId,
                age.toDays(),
            )
        } catch (e: Exception) {
            log.warn("신규 워크스페이스 판정 실패: noteId={}, exception={}", noteId, e.javaClass.simpleName)
        }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}
