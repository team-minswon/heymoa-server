package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.Analysis
import org.springframework.data.jpa.repository.JpaRepository
import java.util.*

interface AnalysisJpaRepository : JpaRepository<Analysis, Long> {
    fun findByPublicId(publicId: UUID): Analysis?
}
