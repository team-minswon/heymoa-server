package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectTaskCommand
import com.heymoa.project.application.dto.ProjectTaskResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateProjectTaskService(private val tasks: CreateProjectTaskHandler) {
    @Transactional
    operator fun invoke(command: CreateProjectTaskCommand): ProjectTaskResult = tasks.create(command)
}
