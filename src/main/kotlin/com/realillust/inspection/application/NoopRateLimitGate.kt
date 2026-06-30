package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopRateLimitGate : RateLimitGate {
    override fun check(context: InspectionAdmissionContext) = Unit
}
