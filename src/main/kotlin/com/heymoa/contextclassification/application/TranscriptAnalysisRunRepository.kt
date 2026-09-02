package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunRepository {
    /** 같은 id 가 이미 있으면 넣지 않고 false 다. */
    fun saveIfAbsent(run: TranscriptAnalysisRun): Boolean

    fun findById(id: String): TranscriptAnalysisRun?

    fun findByIdForUpdate(id: String): TranscriptAnalysisRun?
}
