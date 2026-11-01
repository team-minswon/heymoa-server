package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationJob
import java.time.Instant

interface DiarizationJobRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 모델은 영속 컨텍스트에 붙어 있지 않아
     * **바꾼 뒤에는 이 메서드를 불러야 DB 에 간다.** 반환값이 id 가 채워진 모델이다.
     */
    fun save(job: DiarizationJob): DiarizationJob

    fun findById(id: String): DiarizationJob?

    fun findByIdForUpdate(id: String): DiarizationJob?

    /** 매핑은 지연 로딩이다. [DiarizationJob.mappingResult] 는 트랜잭션 안에서만 읽는다. */
    fun findByNoteId(noteId: String): DiarizationJob?

    fun existsByNoteId(noteId: String): Boolean

    fun findByProviderJobIdForUpdate(providerJobId: String): DiarizationJob?

    /** 잠그기 전에 노트 id 만 얻는다. 잠그는 순서가 회의 → 잡이라 잡을 먼저 실으면 안 된다. */
    fun findNoteIdByProviderJobId(providerJobId: String): String?

    /** lease 주인이 [owner] 이고 조립 중일 때만 쓴다. @return 썼으면 `true`. 남이 집었으면 `false` */
    fun recordMerged(id: String, owner: String, key: String, samples: Long, now: Instant): Boolean

    /** lease 주인이 [owner] 이고 제출 중([com.heymoa.diarization.domain.DiarizationStage.SUBMITTING])일 때만 쓴다. 두 번째 제출은 기록되지 않는다. */
    fun recordSubmitted(id: String, owner: String, providerJobId: String, now: Instant): Boolean

    /**
     * 집을 수 있는 잡 하나를 **CAS 로** 집는다.
     *
     * **`SKIP LOCKED` 가 있어야** 서버 두 대가 같은 잡을 안 집는다. 그리고 **만료된 lease 를
     * 다시 집는 조건이 재개 경로다** — 죽은 서버의 잡이 여기로 돌아온다.
     * 조립 시작([DiarizationJob.startAssembling])까지 저장소가 반영해 돌려준다.
     */
    fun claimNext(owner: String, now: Instant, leaseUntil: Instant): DiarizationJob?

    /** 제출됐는데 오래도록 결과가 안 온 잡. 워치독이 조회로 주워 온다. */
    fun findStaleSubmitted(submittedBefore: Instant, limit: Int): List<DiarizationJob>

    /** 제출 중인 채 lease 가 만료된 잡. 작업자가 업체 호출 도중 죽었다 — 업체가 받았는지 모른다. */
    fun findStaleSubmittingIds(now: Instant, limit: Int): List<String>

    /** [createdBefore] 전에 만들어졌는데 아직 업체에 내지 못한(조립 대기·조립 중) 잡. 워치독이 실패로 마감한다. */
    fun findUnsubmittedCreatedBeforeIds(createdBefore: Instant, limit: Int): List<String>
}
