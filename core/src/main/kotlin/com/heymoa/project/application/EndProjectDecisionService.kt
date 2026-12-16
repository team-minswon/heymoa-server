package com.heymoa.project.application

import com.heymoa.project.application.dto.EndProjectDecisionCommand
import com.heymoa.project.application.dto.ProjectDecisionResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class EndProjectDecisionService(
    private val write: WriteProjectDecisionHandler,
    private val decisions: ReadProjectDecisionsHandler,
) {
    @Transactional
    operator fun invoke(command: EndProjectDecisionCommand): ProjectDecisionResult {
        write.end(command.decision, command.reason)
        return decisions.find(command.decision.projectId, command.decision.decisionId)
    }
}
