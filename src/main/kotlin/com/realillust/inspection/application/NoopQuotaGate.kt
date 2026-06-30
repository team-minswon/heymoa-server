package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext
import org.springframework.stereotype.Component

@Component
class NoopQuotaGate : QuotaGate {
    override fun reserve(context: InspectionAdmissionContext) = Unit
}
