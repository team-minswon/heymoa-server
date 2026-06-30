package com.realillust.analysis.application

import com.realillust.analysis.domain.Analysis
import java.util.UUID

interface AnalysisRepository {
    fun save(analysis: Analysis): Analysis
    fun findByPublicId(publicId: UUID): Analysis?
}
