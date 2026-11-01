package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.application.DiarizationTurnRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationTurn
import org.springframework.data.domain.Pageable
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class DiarizationJobRepositoryImpl(private val jpa: DiarizationJobJpaRepository) : DiarizationJobRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 가 채워진 모델이다.
     * `findByIdForUpdate` 로 이미 잠가 읽은 행이면 같은 트랜잭션의 그 인스턴스를 그대로 갱신하고, 잠금은 그대로다.
     */
    override fun save(job: DiarizationJob): DiarizationJob {
        val entity = job.id
            ?.let { id -> requireNotNull(jpa.findByIdOrNull(id)) { "화자 분리 잡이 없습니다: id=$id" } }
            ?.also { it.reflect(job) }
            ?: DiarizationJobEntity.from(job)
        return jpa.save(entity).toDomain()
    }

    override fun findById(id: String): DiarizationJob? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): DiarizationJob? = jpa.findByIdForUpdate(id)?.toDomain()

    override fun findByNoteId(noteId: String): DiarizationJob? = jpa.findByNoteId(noteId)?.toDomain()

    override fun existsByNoteId(noteId: String): Boolean = jpa.existsByNoteId(noteId)

    override fun findByProviderJobIdForUpdate(providerJobId: String): DiarizationJob? =
        jpa.findByProviderJobIdForUpdate(providerJobId)?.toDomain()

    override fun findNoteIdByProviderJobId(providerJobId: String): String? =
        jpa.findNoteIdByProviderJobId(providerJobId)

    override fun recordMerged(id: String, owner: String, key: String, samples: Long, now: Instant): Boolean =
        jpa.recordMerged(id, owner, key, samples, now) == 1

    override fun recordSubmitted(id: String, owner: String, providerJobId: String, now: Instant): Boolean =
        jpa.recordSubmitted(id, owner, providerJobId, now) == 1

    /**
     * id 를 native 로 집고 엔티티는 다시 읽는다. **`SKIP LOCKED` 는 JPQL 에 없다** — 그것을
     * 포기하면 인스턴스 둘이 같은 잡에 줄을 서고, 앞이 끝날 때까지 뒤가 통째로 멈춘다.
     * 조립 시작(lease 쓰기)은 모델에서 하고 곧바로 반영한다.
     */
    override fun claimNext(owner: String, now: Instant, leaseUntil: Instant): DiarizationJob? {
        val entity = jpa.claimNextId(now)?.let { jpa.findByIdOrNull(it) } ?: return null
        val job = entity.toDomain().apply { startAssembling(owner, leaseUntil) }
        entity.reflect(job)
        return entity.toDomain()
    }

    override fun findStaleSubmitted(submittedBefore: Instant, limit: Int): List<DiarizationJob> =
        jpa.findStaleSubmitted(submittedBefore, Pageable.ofSize(limit)).map { it.toDomain() }

    override fun findStaleSubmittingIds(now: Instant, limit: Int): List<String> =
        jpa.findStaleSubmittingIds(now, Pageable.ofSize(limit))

    override fun findUnsubmittedCreatedBeforeIds(createdBefore: Instant, limit: Int): List<String> =
        jpa.findUnsubmittedCreatedBeforeIds(createdBefore, Pageable.ofSize(limit))
}

@Repository
class DiarizationTurnRepositoryImpl(private val jpa: DiarizationTurnJpaRepository) : DiarizationTurnRepository {
    override fun saveAll(turns: List<DiarizationTurn>): List<DiarizationTurn> =
        jpa.saveAll(turns.map(DiarizationTurnEntity::from)).map { it.toDomain() }

    override fun countByJobId(diarizationJobId: String): Long = jpa.countByDiarizationJobId(diarizationJobId)

    override fun findAllByJobId(diarizationJobId: String): List<DiarizationTurn> =
        jpa.findAllByDiarizationJobIdOrderByStartedAtMs(diarizationJobId).map { it.toDomain() }
}
