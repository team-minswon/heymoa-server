package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.dto.MeetingRetainedResult
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisPreviousResultHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val reader: MeetingAnalysisResponseReader,
) {
    fun callback(previousRunId: String?): MeetingAnalysisReceipt? {
        if (previousRunId == null) return null
        val previous = requests.findByRunId(previousRunId)
            ?: throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.PREVIOUS_RUN_UNKNOWN)
        return reader.readStored(
            previous.callbackBody
                ?: throw MeetingAnalysisRequestConflictException(
                    MeetingAnalysisConflictReason.PREVIOUS_CALLBACK_MISSING,
                ),
        )
    }

    fun retained(
        previous: MeetingAnalysisReceipt?,
        requested: List<MeetingAnalysisRegion>,
    ): List<MeetingRetainedResult> = MeetingAnalysisRegion.entries.filterNot { it in requested }.map { region ->
        if (previous ==
            null
        ) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.RETAINED_UNAVAILABLE)
        }
        val success = previous.regions.singleOrNull {
            it.region == region && it.status == MeetingRegionStatus.SUCCEEDED
        }
        if (success != null) {
            MeetingRetainedResult(region, previous.runId, requireNotNull(success.resultVersion))
        } else {
            previous.retainedResults.singleOrNull { it.region == region }
                ?: throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.RETAINED_UNAVAILABLE)
        }
    }
}
