package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentWriteOperation
import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

@Component
class AgentApiMetrics {
    private val registry = Metrics.globalRegistry

    fun writeFinished(operation: AgentWriteOperation, outcome: String) =
        registry.counter("agentapi.write.finished", "operation", operation.name, "outcome", outcome).increment()

    companion object {
        const val SUCCESS = "success"
        const val ERROR = "error"
    }
}
