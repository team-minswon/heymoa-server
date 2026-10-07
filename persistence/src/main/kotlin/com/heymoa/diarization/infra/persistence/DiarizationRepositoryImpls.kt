package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationTurn
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class DiarizationJobRepositoryImpl(private val jpa: DiarizationJobJpaRepository) : DiarizationJobRepository {
    override fun save(job: DiarizationJob): DiarizationJob = jpa.save(job)

    override fun findById(id: String): DiarizationJob? = jpa.findById(id).orElse(null)

    override fun findByIdForUpdate(id: String): DiarizationJob? = jpa.findByIdForUpdate(id)

    override fun findByNoteId(noteId: String): DiarizationJob? = jpa.findByNoteId(noteId)

    override fun existsByNoteId(noteId: String): Boolean = jpa.existsByNoteId(noteId)

    override fun findByProviderJobIdForUpdate(providerJobId: String): DiarizationJob? =
        jpa.findByProviderJobIdForUpdate(providerJobId)

    override fun findNoteIdByProviderJobId(providerJobId: String): String? =
        jpa.findNoteIdByProviderJobId(providerJobId)

    override fun recordMerged(id: String, owner: String, key: String, samples: Long, now: Instant): Boolean =
        jpa.recordMerged(id, owner, key, samples, now) == 1

    override fun recordSubmitted(id: String, owner: String, providerJobId: String, now: Instant): Boolean =
        jpa.recordSubmitted(id, owner, providerJobId, now) == 1

    /**
     * id 를 native 로 집고 엔티티는 다시 읽는다. **`SKIP LOCKED` 는 JPQL 에 없다** — 그것을
     * 포기하면 인스턴스 둘이 같은 잡에 줄을 서고, 앞이 끝날 때까지 뒤가 통째로 멈춘다.
     */
    override fun claimNext(owner: String, now: Instant, leaseUntil: Instant): DiarizationJob? = jpa.claimNextId(now)
        ?.let { jpa.findById(it).orElse(null) }
        ?.apply { startAssembling(owner, leaseUntil) }

    override fun findStaleSubmitted(submittedBefore: Instant, limit: Int): List<DiarizationJob> =
        jpa.findStaleSubmitted(submittedBefore).take(limit)
}

@Repository
class DiarizationTurnRepositoryImpl(private val jpa: DiarizationTurnJpaRepository) : DiarizationTurnRepository {
    override fun saveAll(turns: List<DiarizationTurn>): List<DiarizationTurn> = jpa.saveAll(turns)

    override fun countByJobId(diarizationJobId: String): Long = jpa.countByDiarizationJobId(diarizationJobId)

    override fun findAllByJobId(diarizationJobId: String): List<DiarizationTurn> =
        jpa.findAllByDiarizationJobIdOrderByStartedAtMs(diarizationJobId)
}
