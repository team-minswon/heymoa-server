package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.TranscriptAnalysisRunRepository
import com.heymoa.contextclassification.domain.TranscriptAnalysisRun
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

    override fun findById(id: String): TranscriptAnalysisRun? = jpaRepository.findByIdOrNull(id)

    override fun findByIdForUpdate(id: String): TranscriptAnalysisRun? = jpaRepository.findByIdForUpdate(id)

    override fun claimUnpublished(limit: Int): List<TranscriptAnalysisRun> =
        jpaRepository.findUnpublished(Pageable.ofSize(limit))
}
