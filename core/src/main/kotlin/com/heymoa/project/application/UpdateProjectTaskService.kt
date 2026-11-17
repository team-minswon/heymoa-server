package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectTaskResult
import com.heymoa.project.application.dto.UpdateProjectTaskCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateProjectTaskService(private val tasks: PatchProjectTaskHandler) {
    @Transactional
    operator fun invoke(command: UpdateProjectTaskCommand): ProjectTaskResult {
        val (project, task) = tasks.lock(command.userId, command.workspaceId, command.projectId, command.taskId)
        return tasks.revise(project, task, command)
    }
}
