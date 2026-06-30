package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext

interface QuotaGate {
    fun reserve(context: AnalysisAdmissionContext)
}
