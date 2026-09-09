package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import java.time.Instant

interface DiarizationJobRepository {
    fun save(job: DiarizationJob): DiarizationJob

    fun findById(id: String): DiarizationJob?

    fun findByIdForUpdate(id: String): DiarizationJob?

    fun findByNoteId(noteId: String): DiarizationJob?

    fun findByProviderJobId(providerJobId: String): DiarizationJob?

    fun findByProviderJobIdForUpdate(providerJobId: String): DiarizationJob?

    /**
     * 집을 수 있는 잡 하나를 **CAS 로** 집는다.
     *
     * **`SKIP LOCKED` 가 있어야** 서버 두 대가 같은 잡을 안 집는다. 그리고 **만료된 lease 를
     * 다시 집는 조건이 재개 경로다** — 죽은 서버의 잡이 여기로 돌아온다.
     */
    fun claimNext(owner: String, now: Instant, leaseUntil: Instant): DiarizationJob?

    /** 제출됐는데 오래도록 결과가 안 온 잡. 워치독이 조회로 주워 온다. */
    fun findStaleSubmitted(submittedBefore: Instant, limit: Int): List<DiarizationJob>
}
