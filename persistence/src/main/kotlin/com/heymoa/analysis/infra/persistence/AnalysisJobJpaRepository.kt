package com.heymoa.analysis.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface AnalysisJobJpaRepository : JpaRepository<AnalysisJobEntity, String>
