package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.MeetingAnalysisLifecycleLog
import com.heymoa.common.domain.reject
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReceiveMeetingAnalysisCallbackService(
    private val requests: MeetingAnalysisRequestRepository,
    private val source: MeetingAnalysisSourceMatchHandler,
    private val lifecycle: MeetingAnalysisLifecycleLog,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveMeetingAnalysisCommand) {
        val request = requests.findByIdForUpdate(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        val scope = source.match(request, command.receipt)
        reject(
            MeetingAnalysisRejectReason.REFERENCE_OUT_OF_SCOPE to
                command.results.values.any { !scope.references.containsAll(it.references) },
            MeetingAnalysisRejectReason.CITATION_OUT_OF_SCOPE to
                command.results.values.any { !scope.segments.containsAll(it.citations) },
        ) { MeetingAnalysisResultInvalidException(it) }
        request.bindExecution(command.receipt.runId, command.receipt.inputVersion)
        if (request.callbackBody != null) {
            if (!requests.matchesCallback(requestId, command.callbackBody)) {
                throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.CALLBACK_BODY_DIFFERENT)
            }
            return
        }
        request.storeCallback(command.callbackBody)
        lifecycle.completed(
            requestId,
            request.noteId,
            command.receipt.runId,
            command.receipt.regions.count { it.status == MeetingRegionStatus.SUCCEEDED },
            command.receipt.regions.count { it.status == MeetingRegionStatus.FAILED },
        )
    }
}
