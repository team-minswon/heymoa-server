package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext

interface IdempotencyGate {
    fun check(context: InspectionAdmissionContext)
}
