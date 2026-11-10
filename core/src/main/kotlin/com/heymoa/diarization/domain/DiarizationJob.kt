package com.heymoa.diarization.domain

import java.time.Duration
import java.time.Instant

/**
 * 회의 하나의 화자 분리 (APP-419). **이 행이 큐다** — SQS 를 안 쓴다.
 *
 * **모든 외부 작업 전에 상태를 먼저 쓴다.** Spring graceful shutdown 이 20초이고 Docker 가
 * 30초에 죽이는데 조립은 몇 분이라, **장시간 조립은 배포할 때마다 반드시 중단된다.**
 * 그래서 설계의 중심이 「빠르게 하기」가 아니라 **「어디까지 갔는지 남기기」**다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다(APP-948). [id] 는 저장 전에는 null 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다.
 * 영속 컨텍스트에 붙어 있지 않아 바꾼 뒤에는 `save` 를 명시해야 DB 에 반영된다.
 */
class DiarizationJob private constructor(
    val id: String?,
    val noteId: String,
    /**
     * 잡을 만든 순간의 참여자 수(계정·임시 모두). 보통 회의 종료 때고, 소리가 늦게 봉인된 회의는 그 봉인 때다.
     * 제출 때 다시 세지 않는다 — 조립은 배포마다 끊겨 다시 집히는데, 그 사이 참여자를 고치면 같은 회의가
     * 시도마다 다른 요청이 된다 (APP-720). null 은 힌트 없음이다.
     */
    val participantCount: Int?,
    stage: DiarizationStage,
    outcome: DiarizationOutcome?,
    mergedS3Key: String?,
    mergedSamples: Long?,
    mergedResampled: Boolean,
    providerJobId: String?,
    submittedAt: Instant?,
    leaseOwner: String?,
    leaseExpiresAt: Instant?,
    failureReason: String?,
    mappedAt: Instant?,
    rawResult: String?,
    rawResultOrigin: String?,
    rawResultAt: Instant?,
    mappings: Lazy<List<DiarizationSegmentMapping>>,
    /** 행의 감사 시각입니다. 저장 전에는 null 이고 저장소가 되살린 모델에만 있습니다. */
    val createdAt: Instant? = null,
    val updatedAt: Instant? = null,
) {
    var stage: DiarizationStage = stage
        private set

    var outcome: DiarizationOutcome? = outcome
        private set

    var mergedS3Key: String? = mergedS3Key
        private set

    var mergedSamples: Long? = mergedSamples
        private set

    var mergedResampled: Boolean = mergedResampled
        private set

    var providerJobId: String? = providerJobId
        private set

    var submittedAt: Instant? = submittedAt
        private set

    var leaseOwner: String? = leaseOwner
        private set

    var leaseExpiresAt: Instant? = leaseExpiresAt
        private set

    var failureReason: String? = failureReason
        private set

    var mappedAt: Instant? = mappedAt
        private set

    /** 업체 결과 원문. 매핑이 안 쓰는 필드(`warning`·`exclusiveDiarization`·신뢰도)를 나중에 보려고 남긴다. */
    var rawResult: String? = rawResult
        private set

    /**
     * [ORIGIN_WEBHOOK]·[ORIGIN_POLL] 말고 운영자가 손으로 넣는 `shadow-rerun` 이 있다. enum 으로 두면
     * 그 행을 읽는 순간 매핑이 던져 잡 전체를 못 읽는다.
     */
    var rawResultOrigin: String? = rawResultOrigin
        private set

    var rawResultAt: Instant? = rawResultAt
        private set

    /** 상한을 넘으면 남기지 않고 false 를 준다. 원문이 없어도 결과 처리는 이어간다. */
    fun keepRawResult(raw: String, origin: String, at: Instant): Boolean {
        if (raw.toByteArray(Charsets.UTF_8).size > RAW_RESULT_MAX_BYTES) return false
        rawResult = raw
        rawResultOrigin = origin
        rawResultAt = at
        return true
    }

    /**
     * 매핑 줄은 처리가 끝난 잡에서만 의미가 있고 많을 수 있어(수천 줄) **읽을 때 바로 싣지 않는다** (APP-744).
     * 저장소가 되살릴 때 지연 로딩 컬렉션을 읽는 함수를 넘기고, 처음 읽는 순간 평가된다 — 트랜잭션 안에서만 읽는다.
     */
    private var mappings: Lazy<List<DiarizationSegmentMapping>> = mappings

    /** null은 처리 출처 부재, 빈 목록은 실제로 검사한 전사가 없음을 뜻합니다. */
    val mappingResult: List<DiarizationSegmentMapping>?
        get() = if (mappedAt == null) null else mappings.value

    fun completeMapping(result: List<DiarizationSegmentMapping>, at: Instant) {
        check(!hasResult()) { "종결된 화자 처리 결과를 덮을 수 없습니다." }
        require(result.map { it.segmentId }.distinct().size == result.size) { "처리 대상 전사가 중복됐습니다." }
        awaitReview(DiarizationOutcome.SUCCEEDED)
        mappings = lazyOf(result.toList())
        mappedAt = at
    }

    /** 조립을 시작한다. lease 는 CAS 로 이미 잡혀 있다. */
    fun startAssembling(owner: String, expiresAt: Instant) {
        stage = DiarizationStage.ASSEMBLING
        leaseOwner = owner
        leaseExpiresAt = expiresAt
    }

    /**
     * 합본이 S3 에 올라갔다. **여기서 죽으면 조립만 다시 한다** — 입력이 불변이라 같은
     * 결과가 나오고, S3 에 남는 고아 객체는 수명주기가 청소한다.
     */
    fun recordMerged(s3Key: String, samples: Long, resampled: Boolean) {
        require(samples > 0) { "합본 샘플 수는 양수여야 합니다." }
        mergedS3Key = s3Key
        mergedSamples = samples
        mergedResampled = resampled
    }

    /**
     * 업체에 내기 직전. 잡 행의 잠금 아래에서 부른다 — 노트 삭제와 직렬화되는 자리다([DiarizationStage.SUBMITTING]).
     *
     * @return 내 lease 이고 합본까지 기록한 조립 단계일 때만 `true`. 남이 다시 집었으면 `false` 이고, 제출하면 같은 회의를 두 번 낸다
     */
    fun beginSubmit(owner: String): Boolean {
        if (leaseOwner != owner || stage != DiarizationStage.ASSEMBLING || mergedS3Key == null) return false
        stage = DiarizationStage.SUBMITTING
        return true
    }

    /**
     * 업체에 보냈다. **HTTP 응답을 받은 다음 줄에서 부른다.**
     *
     * 제출은 됐는데 이 값을 못 쓰고 죽는 것이 가장 나쁘다 — 잡이 도는데 우리가 모르고,
     * 재개하면 **다시 제출해서 중복 과금**이 난다.
     */
    fun recordSubmitted(providerJobId: String, at: Instant) {
        require(providerJobId.isNotBlank()) { "업체 잡 ID는 비어 있을 수 없습니다." }
        this.providerJobId = providerJobId
        submittedAt = at
        stage = DiarizationStage.SUBMITTED
        // **조립은 여기서 끝난다.** 이 뒤의 기다림은 워치독의 몫이라 lease 를 들고 있을
        // 이유가 없고, 들고 있으면 만료된 owner 가 행에 남아 「누가 잡고 있나」를 흐린다
        clearLease()
    }

    /**
     * 사람이 이름을 달 차례로 보낸다. **화자가 없어도, 실패해도 여기로 온다** —
     * 그래야 화자 없이 흐름이 끝난다.
     */
    fun awaitReview(outcome: DiarizationOutcome, failureReason: String? = null) {
        stage = DiarizationStage.AWAITING_REVIEW
        this.outcome = outcome
        this.failureReason = failureReason
        mappings = lazyOf(emptyList())
        mappedAt = null
        clearLease()
    }

    fun confirm() {
        stage = DiarizationStage.CONFIRMED
    }

    /**
     * lease 를 놓고 **단계를 [DiarizationStage.READY] 로 되돌린다.** 다음 주기에 누구든 집는다.
     *
     * 🔴 **단계를 안 되돌리면 잡이 영구히 멈춘다.** 집는 쿼리의 조건이
     * `stage = 'READY' OR (stage = 'ASSEMBLING' AND lease_expires_at < :now)` 인데, SQL 에서
     * `NULL < :now` 는 참이 아니라 **UNKNOWN** 이다. `ASSEMBLING` 인 채로 만료 시각만 비우면
     * 두 갈래 어디에도 안 걸려서, 「다음 주기에 다시 집힌다」가 「아무도 못 집는다」가 된다.
     *
     * **내 lease 일 때만 놓는다.** 조립이 lease 기간을 넘겨 다른 인스턴스가 이미 다시 집었으면
     * 지금 지우는 것은 **남의 lease** 다 — 그러면 둘이 같은 합본을 업체에 두 번 내고 과금이
     * 두 번 나간다.
     *
     * @return 실제로 놓았으면 `true`. 남이 이미 집었으면 `false`
     */
    fun releaseLease(owner: String): Boolean {
        if (leaseOwner != owner) return false
        stage = DiarizationStage.READY
        clearLease()
        return true
    }

    /**
     * lease 칸만 비운다. **[releaseLease] 와 뜻이 다르다** — 이쪽은 단계가 이미 앞으로 나아간
     * 뒤(`SUBMITTED`·`AWAITING_REVIEW`) 「이제 아무도 안 잡고 있다」를 적는 것이고, 저쪽은
     * 「다시 집어 가라」다. 한 이름으로 두면 재시도 경로가 잡을 영구히 묶는다.
     */
    private fun clearLease() {
        leaseOwner = null
        leaseExpiresAt = null
    }

    /**
     * 종료(배포) 인터럽트로 조립이 끊겼다 (APP-757).
     *
     * **[DiarizationStage.SUBMITTING] 이면 놓지 않고 실패로 확인 대기에 보낸다.** 업체가 이미 받았을 수 있다 — 놓으면 남이 다시
     * 조립해 **두 번 내고**, 첫 업체 잡 번호는 영영 모른다. 그 전(조립·업로드·URL 서명)이면 조립만 다시 하면 되므로
     * 놓아서 다시 집히게 한다. 판정은 메모리 표시가 아니라 이 단계다 — 프로세스가 죽어도 남는다.
     */
    fun interrupt(owner: String, reason: String): Interruption {
        if (leaseOwner != owner) return Interruption.NOT_OWNER
        if (stage == DiarizationStage.SUBMITTING) {
            awaitReview(DiarizationOutcome.FAILED, reason)
            return Interruption.FAILED
        }
        releaseLease(owner)
        return Interruption.RELEASED
    }

    enum class Interruption { RELEASED, FAILED, NOT_OWNER }

    /**
     * 처음 집힌 잡이 만들어진 뒤 [now] 까지 기다린 시간입니다. 다시 집힌 잡(반납·lease 만료)과 저장 전 잡은 null 입니다.
     * **집은 직후, 그 트랜잭션이 flush 하기 전의 모델에서만 맞습니다** — 감사 시각이 아직 집기 전 값입니다.
     *
     * shortcut: 첫 집음을 「수정 시각 = 생성 시각」으로 판정합니다(집기·반납·마감은 모두 행을 고쳐 수정 시각을 옮깁니다).
     * 집기 전에 잡 행을 고치는 경로가 생기면 첫 집음 시각 열을 따로 둬야 합니다.
     */
    fun firstClaimWait(now: Instant): Duration? {
        val created = createdAt ?: return null
        if (updatedAt != created) return null
        return Duration.between(created, now).coerceAtLeast(Duration.ZERO)
    }

    /** 이미 결과를 받은 잡인가. webhook 이 두 번 와도 turn 을 다시 안 쓰게 가른다. */
    fun hasResult(): Boolean = outcome != null

    companion object {
        /** 프레임 단위 확률(`confidence`·`*Probability`)을 켜면 수 MB 가 된다. 잡 행을 읽을 때마다 딸려 오는 열이다. */
        const val RAW_RESULT_MAX_BYTES = 2 * 1024 * 1024
        const val ORIGIN_WEBHOOK = "webhook"
        const val ORIGIN_POLL = "poll"

        fun create(noteId: String, participantCount: Int? = null): DiarizationJob = DiarizationJob(
            id = null,
            noteId = noteId,
            participantCount = participantCount,
            stage = DiarizationStage.READY,
            outcome = null,
            mergedS3Key = null,
            mergedSamples = null,
            mergedResampled = false,
            providerJobId = null,
            submittedAt = null,
            leaseOwner = null,
            leaseExpiresAt = null,
            failureReason = null,
            mappedAt = null,
            rawResult = null,
            rawResultOrigin = null,
            rawResultAt = null,
            mappings = lazyOf(emptyList()),
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. [mappings] 는 처음 읽을 때 평가된다. */
        fun restore(
            id: String,
            noteId: String,
            participantCount: Int?,
            stage: DiarizationStage,
            outcome: DiarizationOutcome?,
            mergedS3Key: String?,
            mergedSamples: Long?,
            mergedResampled: Boolean,
            providerJobId: String?,
            submittedAt: Instant?,
            leaseOwner: String?,
            leaseExpiresAt: Instant?,
            failureReason: String?,
            mappedAt: Instant?,
            rawResult: String?,
            rawResultOrigin: String?,
            rawResultAt: Instant?,
            mappings: () -> List<DiarizationSegmentMapping>,
            createdAt: Instant? = null,
            updatedAt: Instant? = null,
        ): DiarizationJob = DiarizationJob(
            id, noteId, participantCount, stage, outcome, mergedS3Key, mergedSamples, mergedResampled,
            providerJobId, submittedAt, leaseOwner, leaseExpiresAt, failureReason, mappedAt,
            rawResult, rawResultOrigin, rawResultAt, lazy(mappings), createdAt, updatedAt,
        )
    }
}
