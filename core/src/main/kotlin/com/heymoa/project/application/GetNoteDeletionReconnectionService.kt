package com.heymoa.project.application

import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.domain.MeetingAnalysisRequestKind
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class GetNoteDeletionReconnectionService(
    private val requests: MeetingAnalysisRequestRepository,
    private val inputs: NoteDeletionReconnectionInputsHandler,
    private val codec: NoteDeletionReconnectionCodec,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(requestId: String): String {
        val request = requests.findById(requestId) ?: throw MeetingAnalysisRequestNotFoundException()
        if (request.kind != MeetingAnalysisRequestKind.NOTE_DELETION_RECONNECTION ||
            request.inputInvalidated || request.callbackBody != null ||
            request.expired(properties.requestTimeout, clock.instant())
        ) {
            throw MeetingAnalysisRequestNotFoundException()
        }
        val input = codec.readInput(request.requestBody)
        val current = inputs.build(requestId, input.projectId, input.groups)
        if (current?.inputVersion != input.inputVersion) throw MeetingAnalysisRequestNotFoundException()
        return request.requestBody
    }
}
