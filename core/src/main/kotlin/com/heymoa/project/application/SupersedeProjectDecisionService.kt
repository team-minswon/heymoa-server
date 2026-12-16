package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.SupersedeProjectDecisionCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SupersedeProjectDecisionService(
    private val write: WriteProjectDecisionHandler,
    private val decisions: ReadProjectDecisionsHandler,
) {
    @Transactional
    operator fun invoke(command: SupersedeProjectDecisionCommand): ProjectDecisionResult =
        decisions.find(command.decision.projectId, write.supersede(command.decision, command.content))
}
