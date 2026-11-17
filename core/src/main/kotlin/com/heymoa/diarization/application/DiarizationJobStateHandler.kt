package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationStage
import com.heymoa.shared.infra.DiarizationProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

// 같은 클래스 안 호출은 `@Transactional` 프록시를 지나지 않아, 상태를 쓰는 짧은 트랜잭션을 조립 서비스와 다른 빈에 둡니다.
@Component
class DiarizationJobStateHandler(
    private val jobRepository: DiarizationJobRepository,
    private val properties: DiarizationProperties,
    private val clock: Clock,
    private val concludeJob: ConcludeDiarizationJobHandler,
    private val metrics: DiarizationMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun claim(): Claimed? {
        val owner = "$OWNER_PREFIX${UUID.randomUUID()}"
        val now = clock.instant()
        val job = jobRepository.claimNext(owner, now, now.plus(properties.leaseDuration)) ?: return null
        metrics.claimed(job, now)
        log.info("화자 분리 잡 점유 완료: jobId={}, noteId={}, owner={}", job.id, job.noteId, owner)
        return Claimed(requireNotNull(job.id), job.noteId, owner, job.participantCount)
    }

    @Transactional
    fun requeue(jobId: String, owner: String) {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return
        if (job.requeue(owner)) {
            jobRepository.save(job)
        } else {
            log.warn("화자 분리 잡 리스 반납 건너뜀: jobId={}, owner={}, reason=other_owner", jobId, owner)
        }
    }

    @Transactional
    fun settleInterruptedAssembly(jobId: String, owner: String, reason: String): DiarizationJob.Interruption? {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return null
        val result = job.interrupt(owner, reason)
        when (result) {
            DiarizationJob.Interruption.RELEASED -> jobRepository.save(job)
            DiarizationJob.Interruption.FAILED -> concludeJob.recordInterruptedSubmitFailure(job)
            DiarizationJob.Interruption.NOT_OWNER -> Unit
        }
        return result
    }

    @Transactional
    fun recordMerged(jobId: String, owner: String, key: String, samples: Long): Boolean =
        jobRepository.recordMerged(jobId, owner, key, samples, clock.instant())

    fun isDeletedWithNote(jobId: String): Boolean = jobRepository.findById(jobId) == null

    @Transactional
    fun beginSubmit(jobId: String, owner: String): SubmitStart {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return SubmitStart.NOTE_DELETED
        if (!job.beginSubmit(owner)) return SubmitStart.LEASE_LOST
        jobRepository.save(job)
        return SubmitStart.STARTED
    }

    enum class SubmitStart { STARTED, NOTE_DELETED, LEASE_LOST }

    @Transactional
    fun failStaleSubmitting(jobId: String, now: Instant): Boolean {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return false
        val expiresAt = job.leaseExpiresAt
        if (job.stage != DiarizationStage.SUBMITTING || expiresAt == null || !expiresAt.isBefore(now)) return false
        concludeJob.fail(
            job,
            STALE_SUBMITTING_REASON,
            productEventReason = ConcludeDiarizationJobHandler.SUBMIT_LOST_REASON,
        )
        return true
    }

    @Transactional
    fun failUnsubmitted(jobId: String): Boolean {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return false
        if (job.stage != DiarizationStage.READY && job.stage != DiarizationStage.ASSEMBLING) return false
        concludeJob.fail(job, UNSUBMITTED_EXPIRED_REASON, productEventReason = "assembly_expired")
        return true
    }

    @Transactional
    fun recordSubmitted(jobId: String, owner: String, providerJobId: String): Boolean =
        jobRepository.recordSubmitted(jobId, owner, providerJobId, clock.instant())

    @Transactional
    fun concludeFailed(jobId: String, reason: String?, failureCode: String, owner: String? = null) {
        val job = lockUnconcluded(jobId, owner) ?: return
        concludeJob.fail(job, reason, productEventReason = failureCode)
    }

    @Transactional
    fun concludeWithoutAudio(jobId: String, owner: String) {
        val job = lockUnconcluded(jobId, owner) ?: return
        concludeJob.concludeWithoutAudio(job)
    }

    private fun lockUnconcluded(jobId: String, owner: String?): DiarizationJob? {
        val job = jobRepository.findByIdForUpdate(jobId) ?: return null
        if (owner != null && job.leaseOwner != owner) {
            log.warn("화자 분리 잡 마감 건너뜀: jobId={}, owner={}, reason=lease_lost", jobId, owner)
            return null
        }
        if (job.isConcluded()) return null
        return job
    }

    private companion object {
        const val OWNER_PREFIX = "assembler-"
        const val STALE_SUBMITTING_REASON = "업체 제출 도중 작업자가 끊겨 접수 여부를 모릅니다"
        const val UNSUBMITTED_EXPIRED_REASON = "업체에 내지 못한 채 화자 분리 시한(24시간)을 넘겼습니다."
    }

    data class Claimed(val jobId: String, val noteId: String, val owner: String, val participantCount: Int? = null)
}
