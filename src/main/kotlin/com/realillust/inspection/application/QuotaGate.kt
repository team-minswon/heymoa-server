package com.realillust.inspection.application

import com.realillust.inspection.application.dto.InspectionAdmissionContext

interface QuotaGate {
    fun reserve(context: InspectionAdmissionContext)
}
