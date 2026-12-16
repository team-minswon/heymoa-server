package com.heymoa.project.application

import com.heymoa.project.application.dto.CreateProjectDecisionCommand
import com.heymoa.project.application.dto.ProjectDecisionResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateProjectDecisionService(
    private val write: WriteProjectDecisionHandler,
    private val decisions: ReadProjectDecisionsHandler,
) {
    @Transactional
    operator fun invoke(command: CreateProjectDecisionCommand): ProjectDecisionResult =
        decisions.find(command.projectId, write.create(command))
}
