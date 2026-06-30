package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext

interface RateLimitGate {
    fun check(context: InspectionAdmissionContext)
}
