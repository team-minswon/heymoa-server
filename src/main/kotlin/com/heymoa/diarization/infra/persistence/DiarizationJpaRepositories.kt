package com.heymoa.diarization.infra.persistence

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationTurn
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface DiarizationJobJpaRepository : JpaRepository<DiarizationJob, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from DiarizationJob j where j.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): DiarizationJob?

    @EntityGraph(attributePaths = ["mappings"])
    fun findByNoteId(noteId: String): DiarizationJob?

    fun findByProviderJobId(providerJobId: String): DiarizationJob?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from DiarizationJob j where j.providerJobId = :providerJobId")
    fun findByProviderJobIdForUpdate(@Param("providerJobId") providerJobId: String): DiarizationJob?

    /**
     * 집을 수 있는 잡 하나의 id. **`SKIP LOCKED` 가 있어야** 두 인스턴스가 같은 잡을 안 집는다.
     *
     * 두 번째 조건이 **재개 경로**다 — lease 가 만료된 `ASSEMBLING` 은 그 잡을 들고 있던
     * 서버가 죽었다는 뜻이라 다시 집어야 한다. 아직 제출 전이므로 다시 조립해도 안전하다.
     *
     * **`SUBMITTED` 를 여기 넣지 않는다.** 업체가 lease 보다 오래 걸리면(워치독은 「도는
     * 중」이면 그대로 둔다) 그 잡이 조립 큐로 돌아와 **다시 조립되고 다시 제출된다** —
     * 과금이 두 배이고 `provider_job_id` 가 덮여서 먼저 보낸 잡의 결과는 영영 못 받는다.
     * 제출 뒤의 복구는 [findStaleSubmitted] 로 조회하는 워치독의 몫이다.
     */
    @Query(
        value = """
            SELECT id FROM diarization_jobs
             WHERE stage = 'READY'
                OR (stage = 'ASSEMBLING' AND lease_expires_at < :now)
             ORDER BY created_at
             LIMIT 1
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun claimNextId(@Param("now") now: Instant): String?

    @Query(
        """
        select j from DiarizationJob j
         where j.stage = com.heymoa.diarization.domain.DiarizationStage.SUBMITTED
           and j.providerJobId is not null
           and j.submittedAt < :before
         order by j.submittedAt
        """,
    )
    fun findStaleSubmitted(@Param("before") before: Instant): List<DiarizationJob>
}

interface DiarizationTurnJpaRepository : JpaRepository<DiarizationTurn, String> {
    fun countByDiarizationJobId(diarizationJobId: String): Long

    fun findAllByDiarizationJobIdOrderByStartedAtMs(diarizationJobId: String): List<DiarizationTurn>
}
