package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.UsageReservationGrant

interface QuotaReserver {
    fun reserve(context: AnalysisAdmissionContext): UsageReservationGrant
}
