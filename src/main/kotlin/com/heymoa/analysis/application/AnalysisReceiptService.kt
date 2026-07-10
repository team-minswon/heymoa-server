package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisAdmissionContext
import com.heymoa.analysis.application.dto.AnalysisReceiptResult
import com.heymoa.analysis.application.dto.CreateAnalysisReceiptCommand
import com.heymoa.analysis.domain.Analysis
import com.heymoa.analysis.domain.AnalysisPublicIdGenerator
import com.heymoa.analysis.domain.AnalysisSource
import com.heymoa.analysis.domain.AnalysisStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class AnalysisReceiptService(
    private val analysisRepository: AnalysisRepository,
    private val analysisPublicIdGenerator: AnalysisPublicIdGenerator,
    private val quotaReserver: QuotaReserver,
    private val analysisUsageHandler: AnalysisUsageHandler,
    private val analysisJobHandler: AnalysisJobHandler,
) {
    @Transactional
    operator fun invoke(command: CreateAnalysisReceiptCommand): AnalysisReceiptResult {
        val context = AnalysisAdmissionContext(
            organizationId = command.organizationId,
            apiKeyId = command.apiKeyId,
            requestPayload = command.requestPayload,
        )

        val usageReservationGrant = quotaReserver.reserve(context)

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
