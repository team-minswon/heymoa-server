package com.realillust.inspection.application

import com.realillust.inspection.application.dto.CreateInspectionReceiptCommand
import com.realillust.inspection.application.dto.InspectionAdmissionContext
import com.realillust.inspection.application.dto.InspectionReceiptResult
import com.realillust.inspection.domain.Inspection
import com.realillust.inspection.domain.InspectionPublicIdGenerator
import com.realillust.inspection.domain.InspectionSource
import com.realillust.inspection.domain.InspectionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class InspectionReceiptService(
    private val inspectionRepository: InspectionRepository,
    private val inspectionPublicIdGenerator: InspectionPublicIdGenerator,
    private val inspectionAdmissionPipeline: InspectionAdmissionPipeline,
) {
    @Transactional
    fun create(command: CreateInspectionReceiptCommand): InspectionReceiptResult {
        val context = InspectionAdmissionContext(
            organizationId = command.organizationId,
            apiKeyId = command.apiKeyId,
            requestPayload = command.requestPayload,
        )
        inspectionAdmissionPipeline.admit(context)

        val saved = inspectionRepository.save(
            Inspection(
                publicId = inspectionPublicIdGenerator.generate(),
                organizationId = command.organizationId,
                apiKeyId = command.apiKeyId,
                source = InspectionSource.API,
                status = InspectionStatus.RECEIVED,
                requestPayload = command.requestPayload,
            ),
        )

        return InspectionReceiptResult(
            inspectionId = saved.publicId,
            status = saved.status.name,
        )
    }
}
