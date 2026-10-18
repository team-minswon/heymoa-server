package com.heymoa.transcription.application

import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.infra.NewWorkspaceAlertProperties
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/**
 * 만든 지 얼마 안 된 워크스페이스에서 회의가 처음 시작되면 로그 한 줄을 남긴다. Grafana 알림이 이 줄을 읽는다.
 *
 * **이 로그 한 줄만 규칙(logging)의 예외다.** 운영자가 Slack 에서 누가 시작했는지 바로 읽도록 사용자 이름(구글 계정 이름)을 싣는다
 * (요청자가 정함). 이메일·회의 제목·참석자 이름은 싣지 않는다. 알림이 `신규 워크스페이스 회의 시작` 문구를 읽으니 바꾸면 규칙도 같이 고친다.
 *
 * 시작 트랜잭션이 커밋된 뒤에 부른다(`afterCommit`). 조회가 실패해도 녹음 시작은 이미 끝났으므로 삼키고 WARN 만 남긴다(알림이 읽는 문구를 안 담는다).
 */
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
