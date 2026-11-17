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

    fun findByNoteId(noteId: String): DiarizationJobEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select j from DiarizationJobEntity j where j.providerJobId = :providerJobId")
    fun findByProviderJobIdForUpdate(@Param("providerJobId") providerJobId: String): DiarizationJobEntity?

    @Query("select j.noteId from DiarizationJobEntity j where j.providerJobId = :providerJobId")
    fun findNoteIdByProviderJobId(@Param("providerJobId") providerJobId: String): String?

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

    // `FOR UPDATE SKIP LOCKED` 라 두 인스턴스가 같은 잡을 집지 않습니다.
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
