package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 사람이 할 일의 값을 통째로 바꿉니다. 기대 판이 다르면 충돌입니다.
 * 잠금·검사·저장·이력은 에이전트의 바꾼 필드만 덮어쓰기와 같은 [PatchProjectTaskHandler] 를 지납니다.
 */
@Service
class UpdateProjectTaskService(private val tasks: PatchProjectTaskHandler) {
    @Transactional
    operator fun invoke(command: UpdateProjectTaskCommand): ProjectTaskResult {
        val (project, task) = tasks.lock(command.userId, command.workspaceId, command.projectId, command.taskId)
        return tasks.revise(project, task, command)
    }
}
