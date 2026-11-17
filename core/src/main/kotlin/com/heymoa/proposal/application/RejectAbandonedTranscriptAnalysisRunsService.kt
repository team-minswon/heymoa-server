package com.heymoa.proposal.application

import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.shared.infra.AnalysisProperties
import org.springframework.stereotype.Service
import java.time.Clock

@Service
class RejectAbandonedTranscriptAnalysisRunsService(
    private val runs: TranscriptAnalysisRunRepository,
    private val reject: RejectTranscriptAnalysisRunHandler,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    operator fun invoke(): Int = runs.findAbandonedIds(clock.instant().minus(properties.requestTimeout), BATCH_SIZE)
        .count { reject(it, TranscriptAnalysisRejectReason.RUN_ABANDONED.name) }

    private companion object {
        const val BATCH_SIZE = 20
    }
}
