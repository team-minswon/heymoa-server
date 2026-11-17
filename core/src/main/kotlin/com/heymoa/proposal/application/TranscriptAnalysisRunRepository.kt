package com.heymoa.proposal.application

import com.heymoa.proposal.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunRepository {
    /** 같은 id 가 이미 있으면 넣지 않고 false 입니다. */
    fun saveIfAbsent(run: TranscriptAnalysisRun): Boolean

    /** 바뀐 run 을 저장하고 저장된 모델을 돌려줍니다. run 은 영속 컨텍스트에 붙어 있지 않아 바꾼 쪽이 명시해서 부릅니다. */
    fun save(run: TranscriptAnalysisRun): TranscriptAnalysisRun

    fun findById(id: String): TranscriptAnalysisRun?

    fun findByIdForUpdate(id: String): TranscriptAnalysisRun?

    fun findNoteIdById(id: String): String?

    fun nextCompletionOrder(noteId: String): Long

    fun findAbandonedIds(startedBefore: java.time.Instant, limit: Int): List<String>

    fun claimUnpublished(limit: Int): List<TranscriptAnalysisRun>
}
