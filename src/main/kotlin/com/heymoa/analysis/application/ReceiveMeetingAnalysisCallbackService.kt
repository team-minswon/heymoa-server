package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ReceiveMeetingAnalysisCallbackService(
    private val requests: MeetingAnalysisRequestRepository,
    private val source: MeetingAnalysisSourceMatchHandler,
) {
    @Transactional
    operator fun invoke(requestId: String, command: ReceiveMeetingAnalysisCommand) {
        val request = requests.findByIdForUpdate(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        val scope = source.match(request, command.receipt)
        if (command.results.values.any {
                !scope.references.containsAll(it.references) || !scope.segments.containsAll(it.citations)
            }
        ) {
            throw MeetingAnalysisResultInvalidException()
        }
        request.bindExecution(command.receipt.runId, command.receipt.inputVersion)
        if (request.callbackBody != null) {
            if (!requests.matchesCallback(
                    requestId,
                    command.callbackBody,
                )
            ) {
                throw MeetingAnalysisRequestConflictException()
            }
            return
        }
        request.storeCallback(command.callbackBody)
    }
}
