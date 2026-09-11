package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.AnalysisJob
import org.springframework.data.jpa.repository.JpaRepository

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJob, String>
