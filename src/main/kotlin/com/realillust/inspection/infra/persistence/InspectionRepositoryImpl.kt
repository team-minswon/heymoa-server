package com.realillust.inspection.infra.persistence

import com.realillust.inspection.application.InspectionRepository
import com.realillust.inspection.domain.Inspection
import org.springframework.stereotype.Repository

@Repository
class InspectionRepositoryImpl(private val inspectionJpaRepository: InspectionJpaRepository) : InspectionRepository {
    override fun save(inspection: Inspection): Inspection = inspectionJpaRepository.save(inspection)

    override fun findByPublicId(publicId: String): Inspection? = inspectionJpaRepository.findByPublicId(publicId)
}
