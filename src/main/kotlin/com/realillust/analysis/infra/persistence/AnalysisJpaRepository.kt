package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.Analysis
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface AnalysisJpaRepository : JpaRepository<Analysis, Long> {
    fun findByPublicId(publicId: UUID): Analysis?
}
