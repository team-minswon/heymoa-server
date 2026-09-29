package com.heymoa.diarization.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant

/**
 * 회의 하나의 화자 분리 (APP-419). **이 행이 큐다** — SQS 를 안 쓴다.
 *
 * **모든 외부 작업 전에 상태를 먼저 쓴다.** Spring graceful shutdown 이 20초이고 Docker 가
 * 30초에 죽이는데 조립은 몇 분이라, **장시간 조립은 배포할 때마다 반드시 중단된다.**
 * 그래서 설계의 중심이 「빠르게 하기」가 아니라 **「어디까지 갔는지 남기기」**다.
 */
@Entity
@Table(name = "diarization_jobs")
class DiarizationJob private constructor(
    @Column(length = 13, nullable = false)
    val noteId: String,
    /**
     * 잡을 만든 순간의 참여자 수(계정·임시 모두). 보통 회의 종료 때고, 소리가 늦게 봉인된 회의는 그 봉인 때다.
     * 제출 때 다시 세지 않는다 — 조립은 배포마다 끊겨 다시 집히는데, 그 사이 참여자를 고치면 같은 회의가
     * 시도마다 다른 요청이 된다 (APP-720). null 은 힌트 없음이다.
     */
    @Column
    val participantCount: Int? = null,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 16, nullable = false)
    var stage: DiarizationStage = DiarizationStage.READY
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var outcome: DiarizationOutcome? = null
        protected set

    @Column(name = "merged_s3_key", columnDefinition = "TEXT")
    var mergedS3Key: String? = null
        protected set

    @Column
    var mergedSamples: Long? = null
        protected set

    @Column(nullable = false)
    var mergedResampled: Boolean = false
        protected set

    @Column(columnDefinition = "TEXT")
    var providerJobId: String? = null
        protected set

    @Column
    var submittedAt: Instant? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var leaseOwner: String? = null
        protected set

    @Column
    var leaseExpiresAt: Instant? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var failureReason: String? = null
        protected set

    @Column
    var mappedAt: Instant? = null
        protected set

    /** 업체 결과 원문. 매핑이 안 쓰는 필드(`warning`·`exclusiveDiarization`·신뢰도)를 나중에 보려고 남긴다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var rawResult: String? = null
        protected set

    /**
     * [ORIGIN_WEBHOOK]·[ORIGIN_POLL] 말고 운영자가 손으로 넣는 `shadow-rerun` 이 있다. enum 으로 두면
     * 그 행을 읽는 순간 매핑이 던져 잡 전체를 못 읽는다.
     */
    @Column(columnDefinition = "TEXT")
    var rawResultOrigin: String? = null
        protected set

    @Column
    var rawResultAt: Instant? = null
        protected set

    /** 상한을 넘으면 남기지 않고 false 를 준다. 원문이 없어도 결과 처리는 이어간다. */
    fun keepRawResult(raw: String, origin: String, at: Instant): Boolean {
        if (raw.toByteArray(Charsets.UTF_8).size > RAW_RESULT_MAX_BYTES) return false
        rawResult = raw
        rawResultOrigin = origin
        rawResultAt = at
        return true
    }

    @ElementCollection
    @CollectionTable(name = "diarization_segment_mappings", joinColumns = [JoinColumn(name = "job_id")])
    protected val mappings: MutableList<DiarizationSegmentMapping> = mutableListOf()

    /** null은 처리 출처 부재, 빈 목록은 실제로 검사한 전사가 없음을 뜻합니다. */
    val mappingResult: List<DiarizationSegmentMapping>?
        get() = if (mappedAt == null) null else mappings.toList()

    fun completeMapping(result: List<DiarizationSegmentMapping>, at: Instant) {
        check(!hasResult()) { "종결된 화자 처리 결과를 덮을 수 없습니다." }
        require(result.map { it.segmentId }.distinct().size == result.size) { "처리 대상 전사가 중복됐습니다." }
        awaitReview(DiarizationOutcome.SUCCEEDED)
        mappings.addAll(result)
        mappedAt = at
    }

    /**
     * 조립을 시작한다. lease 는 CAS 로 이미 잡혀 있다.
     *
     * **앞선 시도의 합본 기록을 지운다.** 그것이 [interrupt] 가 보는 제출 시작 표시라, 남겨 두면 차단기가 미뤄 놓은
     * 잡의 다음 조립이 끊겼을 때 제출 뒤로 오인해 실패로 굳힌다. 조립은 매번 처음부터 하고 같은 키에 다시 올린다.
     */
    fun startAssembling(owner: String, expiresAt: Instant) {
        stage = DiarizationStage.ASSEMBLING
        leaseOwner = owner
        leaseExpiresAt = expiresAt
        mergedS3Key = null
        mergedSamples = null
        mergedResampled = false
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
        mappings.clear()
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
     * **이번 시도가 합본을 기록했으면 놓지 않고 실패로 확인 대기에 보낸다.** 합본 기록 바로 다음이 업체 제출이라 업체가
     * 이미 받았을 수 있다 — 놓으면 남이 다시 조립해 **두 번 내고**, 첫 업체 잡 번호는 영영 모른다. 합본 기록 전이면
     * 조립만 다시 하면 되므로 놓아서 다시 집히게 한다.
     */
    fun interrupt(owner: String, reason: String): Interruption {
        if (leaseOwner != owner) return Interruption.NOT_OWNER
        if (submitStarted()) {
            awaitReview(DiarizationOutcome.FAILED, reason)
            return Interruption.FAILED
        }
        releaseLease(owner)
        return Interruption.RELEASED
    }

    /** 합본 기록이 곧 제출 시작 표시다. [startAssembling] 이 비우므로 이번 lease 의 것만 센다. */
    private fun submitStarted(): Boolean = mergedS3Key != null

    enum class Interruption { RELEASED, FAILED, NOT_OWNER }

    /** 이미 결과를 받은 잡인가. webhook 이 두 번 와도 turn 을 다시 안 쓰게 가른다. */
    fun hasResult(): Boolean = outcome != null

    companion object {
        /** 프레임 단위 확률(`confidence`·`*Probability`)을 켜면 수 MB 가 된다. 잡 행을 읽을 때마다 딸려 오는 열이다. */
        const val RAW_RESULT_MAX_BYTES = 2 * 1024 * 1024
        const val ORIGIN_WEBHOOK = "webhook"
        const val ORIGIN_POLL = "poll"

        fun create(noteId: String, participantCount: Int? = null): DiarizationJob =
            DiarizationJob(noteId, participantCount)
    }
}
