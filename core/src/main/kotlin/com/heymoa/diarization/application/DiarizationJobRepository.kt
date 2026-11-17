package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import java.time.Instant

interface DiarizationJobRepository {
    fun save(job: DiarizationJob): DiarizationJob

    fun findById(id: String): DiarizationJob?

    fun findByIdForUpdate(id: String): DiarizationJob?

    fun findByNoteId(noteId: String): DiarizationJob?

    fun findByProviderJobIdForUpdate(providerJobId: String): DiarizationJob?

    fun findNoteIdByProviderJobId(providerJobId: String): String?

    fun recordMerged(id: String, owner: String, key: String, samples: Long, now: Instant): Boolean

    fun recordSubmitted(id: String, owner: String, providerJobId: String, now: Instant): Boolean

    /** `SKIP LOCKED` 로 집어 두 인스턴스가 같은 잡을 집지 않습니다. */
    fun claimNext(owner: String, now: Instant, leaseUntil: Instant): DiarizationJob?

    fun findStaleSubmitted(submittedBefore: Instant, limit: Int): List<DiarizationJob>

    fun findStaleSubmittingIds(now: Instant, limit: Int): List<String>

    fun findUnsubmittedCreatedBeforeIds(createdBefore: Instant, limit: Int): List<String>
}
