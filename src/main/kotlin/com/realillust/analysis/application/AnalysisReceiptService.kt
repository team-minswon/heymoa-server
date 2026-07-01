package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.AnalysisReceiptResult
import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisPublicIdGenerator
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AnalysisReceiptService(
    private val analysisRepository: AnalysisRepository,
    private val analysisPublicIdGenerator: AnalysisPublicIdGenerator,
    private val analysisAdmissionPipeline: AnalysisAdmissionPipeline,
    private val analysisUsageHandler: AnalysisUsageHandler,
    private val analysisJobHandler: AnalysisJobHandler,
) {
    @Transactional
    fun createAnalysisReceipt(command: CreateAnalysisReceiptCommand): AnalysisReceiptResult {
        val context = AnalysisAdmissionContext(
            organizationId = command.organizationId,
            apiKeyId = command.apiKeyId,
            requestPayload = command.requestPayload,
        )

        val usageReservationGrant = analysisAdmissionPipeline.admit(context)

        val saved = analysisRepository.save(
            Analysis(
                publicId = analysisPublicIdGenerator.generate(),
                organizationId = command.organizationId,
                apiKeyId = command.apiKeyId,
                source = AnalysisSource.API,
                status = AnalysisStatus.RECEIVED,
                requestPayload = command.requestPayload,
            ),
        )
        analysisUsageHandler.createReservation(usageReservationGrant, saved.id)
        analysisJobHandler.create(saved.id)

        return AnalysisReceiptResult(
            analysisId = saved.publicId.toString(),
            status = saved.status.name,
        )
    }
}
