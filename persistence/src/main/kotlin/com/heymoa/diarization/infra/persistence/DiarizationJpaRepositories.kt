package com.heymoa.diarization.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface DiarizationJobJpaRepository : JpaRepository<DiarizationJobEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from DiarizationJobEntity j where j.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): DiarizationJobEntity?

    /** 매핑을 JOIN 으로 싣지 않는다. 잡 행의 `raw_result`(최대 2MB)가 매핑 줄 수만큼 복제된다 (APP-744). */
    fun findByNoteId(noteId: String): DiarizationJobEntity?

    fun existsByNoteId(noteId: String): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from DiarizationJobEntity j where j.providerJobId = :providerJobId")
    fun findByProviderJobIdForUpdate(@Param("providerJobId") providerJobId: String): DiarizationJobEntity?

    @Query("select j.noteId from DiarizationJobEntity j where j.providerJobId = :providerJobId")
    fun findNoteIdByProviderJobId(@Param("providerJobId") providerJobId: String): String?

    /**
     * lease 주인이 아직 나이고 조립 중일 때만 쓴다. lease 를 넘겨 남이 다시 집은 뒤에 늦게 돌아온
     * 작업자가 쓰면 남의 잡을 덮는다 — 특히 `provider_job_id` 를 덮으면 먼저 낸 잡의 결과를 영영 못 받는다.
     */
    @Modifying(clearAutomatically = true)
    @Query(
        """
        update DiarizationJobEntity j
           set j.mergedS3Key = :key, j.mergedSamples = :samples, j.mergedResampled = false, j.updatedAt = :now
         where j.id = :id and j.leaseOwner = :owner
           and j.stage = com.heymoa.diarization.domain.DiarizationStage.ASSEMBLING
        """,
    )
    fun recordMerged(
        @Param("id") id: String,
        @Param("owner") owner: String,
        @Param("key") key: String,
        @Param("samples") samples: Long,
        @Param("now") now: Instant,
    ): Int

    @Modifying(clearAutomatically = true)
    @Query(
        """
        update DiarizationJobEntity j
           set j.providerJobId = :providerJobId, j.submittedAt = :now, j.updatedAt = :now,
               j.stage = com.heymoa.diarization.domain.DiarizationStage.SUBMITTED,
               j.leaseOwner = null, j.leaseExpiresAt = null
         where j.id = :id and j.leaseOwner = :owner and j.providerJobId is null
           and j.stage = com.heymoa.diarization.domain.DiarizationStage.SUBMITTING
        """,
    )
    fun recordSubmitted(
        @Param("id") id: String,
        @Param("owner") owner: String,
        @Param("providerJobId") providerJobId: String,
        @Param("now") now: Instant,
    ): Int

    /**
     * 집을 수 있는 잡 하나의 id. **`SKIP LOCKED` 가 있어야** 두 인스턴스가 같은 잡을 안 집는다.
     *
     * 두 번째 조건이 **재개 경로**다 — lease 가 만료된 `ASSEMBLING` 은 그 잡을 들고 있던
     * 서버가 죽었다는 뜻이라 다시 집어야 한다. 아직 제출 전이므로 다시 조립해도 안전하다.
     *
     * **`SUBMITTING` 도 넣지 않는다.** 업체 호출 도중 죽은 작업자의 잡이라 업체가 받았는지 모른다 — 다시 내면 두 번 과금이다.
     * 워치독이 실패로 마감한다([findStaleSubmittingIds]).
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
        select j from DiarizationJobEntity j
         where j.stage = com.heymoa.diarization.domain.DiarizationStage.SUBMITTED
           and j.providerJobId is not null
           and j.submittedAt < :before
         order by j.submittedAt
        """,
    )
    fun findStaleSubmitted(@Param("before") before: Instant, pageable: Pageable): List<DiarizationJobEntity>

    @Query(
        """
        select j.id from DiarizationJobEntity j
         where j.stage = com.heymoa.diarization.domain.DiarizationStage.SUBMITTING
           and j.leaseExpiresAt < :now
         order by j.leaseExpiresAt
        """,
    )
    fun findStaleSubmittingIds(@Param("now") now: Instant, pageable: Pageable): List<String>

    /** 조립 대기·조립 중인 채 [before] 전에 만들어진 잡. 다른 작업자가 조립 중이어도 뜬다 — 마감은 잡 잠금 아래에서 가린다. */
    @Query(
        """
        select j.id from DiarizationJobEntity j
         where j.stage in (com.heymoa.diarization.domain.DiarizationStage.READY,
                           com.heymoa.diarization.domain.DiarizationStage.ASSEMBLING)
           and j.createdAt < :before
         order by j.createdAt
        """,
    )
    fun findUnsubmittedCreatedBeforeIds(@Param("before") before: Instant, pageable: Pageable): List<String>
}

interface DiarizationTurnJpaRepository : JpaRepository<DiarizationTurnEntity, String> {
    fun countByDiarizationJobId(diarizationJobId: String): Long

    fun findAllByDiarizationJobIdOrderByStartedAtMs(diarizationJobId: String): List<DiarizationTurnEntity>
}
