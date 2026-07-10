package com.heymoa.analysis.application

import com.heymoa.analysis.domain.Analysis
import java.util.*

interface AnalysisRepository {
    fun save(analysis: Analysis): Analysis
    fun findById(id: Long): Analysis?
    fun findByPublicId(publicId: UUID): Analysis?
}
