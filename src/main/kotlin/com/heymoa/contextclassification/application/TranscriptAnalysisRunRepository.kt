package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunRepository {
    /** 같은 id 가 이미 있으면 넣지 않고 false 다. */
    fun saveIfAbsent(run: TranscriptAnalysisRun): Boolean

    fun findById(id: String): TranscriptAnalysisRun?

    fun findByIdForUpdate(id: String): TranscriptAnalysisRun?

    /** 발행 대기 run 을 끝난 순으로 최대 [limit]건 잠가서. 다른 트랜잭션이 잠근 행은 건너뛴다. */
    fun claimUnpublished(limit: Int): List<TranscriptAnalysisRun>
}
