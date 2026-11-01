package com.heymoa.proposal.application

import com.heymoa.proposal.domain.TranscriptAnalysisRun

interface TranscriptAnalysisRunRepository {
    /** 같은 id 가 이미 있으면 넣지 않고 false 다. */
    fun saveIfAbsent(run: TranscriptAnalysisRun): Boolean

    /**
     * 바뀐 run 을 저장하고 저장된 모델을 돌려준다. run 은 영속 컨텍스트에 안 붙어 있어 [complete][TranscriptAnalysisRun.complete]·
     * [reject][TranscriptAnalysisRun.reject]·[publish][TranscriptAnalysisRun.publish] 한 뒤 부르는 쪽이 명시한다.
     */
    fun save(run: TranscriptAnalysisRun): TranscriptAnalysisRun

    fun findById(id: String): TranscriptAnalysisRun?

    fun findByIdForUpdate(id: String): TranscriptAnalysisRun?

    fun findNoteIdById(id: String): String?

    /** 호출자가 note 잠금을 보유한 종결 트랜잭션에서만 발급합니다. */
    fun nextCompletionOrder(noteId: String): Long

    /** [startedBefore] 전에 접수했는데 아직 종결되지 않은 run 의 id 를 먼저 접수한 순으로 최대 [limit]건. */
    fun findAbandonedIds(startedBefore: java.time.Instant, limit: Int): List<String>

    /** 발행 대기 run 을 끝난 순으로 최대 [limit]건 잠가서. 다른 트랜잭션이 잠근 행은 건너뛴다. */
    fun claimUnpublished(limit: Int): List<TranscriptAnalysisRun>
}
