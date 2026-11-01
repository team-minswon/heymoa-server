package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import org.springframework.data.domain.Pageable
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Clock

@Repository
class TranscriptAnalysisRunRepositoryImpl(
    private val jpaRepository: TranscriptAnalysisRunJpaRepository,
    private val clock: Clock,
) : TranscriptAnalysisRunRepository {
    override fun saveIfAbsent(run: TranscriptAnalysisRun): Boolean = jpaRepository.insertIfAbsent(
        id = run.id,
        noteId = run.noteId,
        startSequence = run.startSequence,
        endSequence = run.endSequence,
        dropReasons = run.dropReasons.joinToString(",", "{", "}"),
        now = clock.instant(),
    ) == 1

    /**
     * 저장된 행을 읽어 종결·발행 값을 반영한다. 행은 [saveIfAbsent] 가 먼저 넣으므로 없으면 호출 순서 오류다.
     * 같은 트랜잭션에서 이미 잠가 읽은 행이면 그 인스턴스를 그대로 갱신하고, 잠금은 그대로다.
     */
    override fun save(run: TranscriptAnalysisRun): TranscriptAnalysisRun {
        val entity = requireNotNull(jpaRepository.findByIdOrNull(run.id)) { "run 이 없습니다: id=${run.id}" }
        entity.reflect(run)
        return jpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): TranscriptAnalysisRun? = jpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): TranscriptAnalysisRun? = jpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun findNoteIdById(id: String): String? = jpaRepository.findNoteIdById(id)

    override fun nextCompletionOrder(noteId: String): Long = jpaRepository.nextCompletionOrder(noteId)

    override fun findAbandonedIds(startedBefore: java.time.Instant, limit: Int): List<String> =
        jpaRepository.findAbandonedIds(startedBefore, Pageable.ofSize(limit))

    override fun claimUnpublished(limit: Int): List<TranscriptAnalysisRun> =
        jpaRepository.findUnpublished(Pageable.ofSize(limit)).map { it.toDomain() }
}
