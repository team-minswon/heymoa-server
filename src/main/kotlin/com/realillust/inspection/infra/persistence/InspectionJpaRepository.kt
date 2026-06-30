package com.realillust.inspection.infra.persistence

import com.realillust.inspection.domain.Inspection
import org.springframework.data.jpa.repository.JpaRepository

interface InspectionJpaRepository : JpaRepository<Inspection, Long> {
    fun findByPublicId(publicId: String): Inspection?
}
