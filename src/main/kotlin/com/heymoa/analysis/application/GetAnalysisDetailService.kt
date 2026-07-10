package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisResult
import com.heymoa.analysis.application.exception.AnalysisNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.*

@Service
class GetAnalysisDetailService(private val analysisRepository: AnalysisRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(organizationId: Long, analysisId: UUID): AnalysisResult {
        val analysis = analysisRepository.findByPublicId(analysisId)
            ?: throw AnalysisNotFoundException()

        if (analysis.organizationId != organizationId) {
            throw AnalysisNotFoundException()
        }

        return AnalysisResult(
            analysisId = analysis.publicId.toString(),
            status = analysis.status.name,
        )
    }
}
