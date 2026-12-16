package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.dto.UpdateProjectDecisionCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateProjectDecisionService(
    private val write: WriteProjectDecisionHandler,
    private val decisions: ReadProjectDecisionsHandler,
) {
    @Transactional
    operator fun invoke(command: UpdateProjectDecisionCommand): ProjectDecisionResult {
        write.revise(command.decision, command.content)
        return decisions.find(command.decision.projectId, command.decision.decisionId)
    }
}
