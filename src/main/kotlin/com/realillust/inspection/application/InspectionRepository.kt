package com.realillust.inspection.application

import com.realillust.inspection.domain.Inspection

interface InspectionRepository {
    fun save(inspection: Inspection): Inspection
    fun findByPublicId(publicId: String): Inspection?
}
