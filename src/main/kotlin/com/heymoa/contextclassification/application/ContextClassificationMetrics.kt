package com.heymoa.contextclassification.application

import io.micrometer.core.instrument.Metrics
import org.springframework.stereotype.Component

@Component
class ContextClassificationMetrics {
    fun legacyContextRangeOmitted() = Metrics.globalRegistry.counter(LEGACY_CONTEXT_RANGE_OMITTED).increment()

    companion object {
        const val LEGACY_CONTEXT_RANGE_OMITTED =
            "contextclassification.apply.context_from_sequence.omitted"
    }
}
