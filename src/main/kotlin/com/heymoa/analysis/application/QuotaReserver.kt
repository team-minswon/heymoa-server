package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisAdmissionContext
import com.heymoa.analysis.application.dto.UsageReservationGrant

interface QuotaReserver {
    fun reserve(context: AnalysisAdmissionContext): UsageReservationGrant
}
