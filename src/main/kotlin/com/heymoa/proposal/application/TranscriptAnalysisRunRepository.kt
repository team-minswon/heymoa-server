package com.heymoa.proposal.application

import com.heymoa.proposal.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunRepository {
    /** 같은 id 가 이미 있으면 넣지 않고 false 다. */
    fun saveIfAbsent(run: TranscriptAnalysisRun): Boolean

    fun findById(id: String): TranscriptAnalysisRun?

    fun findByIdForUpdate(id: String): TranscriptAnalysisRun?

    fun findNoteIdById(id: String): String?

    /** 호출자가 note 잠금을 보유한 종결 트랜잭션에서만 발급합니다. */
    fun nextCompletionOrder(noteId: String): Long

    /** 발행 대기 run 을 끝난 순으로 최대 [limit]건 잠가서. 다른 트랜잭션이 잠근 행은 건너뛴다. */
    fun claimUnpublished(limit: Int): List<TranscriptAnalysisRun>
}
