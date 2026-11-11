package com.heymoa.billing.domain

import java.time.Instant
import java.time.YearMonth

/** Free 녹음 지급의 달력월(Asia/Seoul). `[그 달 1일 0시, 다음 달 1일 0시)` 다. */
object FreeMonth {
    fun of(at: Instant): Pair<YearMonth, BillingPeriod> {
        val month = YearMonth.from(at.atZone(BillingAnchor.SEOUL))
        val start = month.atDay(1).atStartOfDay(BillingAnchor.SEOUL).toInstant()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(BillingAnchor.SEOUL).toInstant()
        return month to BillingPeriod(start, end)
    }
}

/** 사용량 기간의 종류. 화면에 나가는 값이라 지급 출처 중 둘만 연다. */
enum class UsagePeriodKind { FREE, PAID }

/**
 * 녹음이 무제한인 지급인가. **판정은 여기 하나다.** 지금은 유료(PAID)가 무제한이고 한도 검사는 FREE 에만 건다. 지급의 제공량 열을
 * 「null = 무제한」으로 바꾸면 이 함수만 고친다.
 */
fun EntitlementGrant.isUnlimitedRecording(): Boolean = sourceKind == GrantSourceKind.PAID

/** 이 지급 기간의 녹음 제공량(샘플). 무제한이면 null 이다. */
fun EntitlementGrant.recordingAllowanceSamples(): Long? =
    if (isUnlimitedRecording()) null else RecordingSamples.ofMillis(recordingAllowanceMs)

/**
 * 녹음 사용량의 단위. 전사 캡처와 같은 16kHz 샘플 수다(`transcription.domain.CaptureContract.SAMPLE_RATE` 와 같아야 한다 —
 * billing 이 transcription 아래 층이라 import 하지 못해 값을 둔다). 내부는 샘플 그대로이고 분 환산은 화면용 응답에서만 한다.
 */
object RecordingSamples {
    const val SAMPLE_RATE = 16_000L
    private const val PER_MINUTE = SAMPLE_RATE * 60

    fun ofMillis(ms: Long): Long = ms * SAMPLE_RATE / 1_000

    /** 표시용 분. 내림이다. */
    fun floorMinutes(samples: Long): Long = samples / PER_MINUTE
}

/**
 * 한 권한(grant) 기간의 녹음 잔고(`billing_usage_periods`). 첫 시작이 지연 생성한다(grant 당 하나). [allowanceSamples] 가 null 이면 무제한이라
 * 예약을 잡지 않고 사용 합계만 센다(표시용). [usedSamples] 는 봉인된 실제 길이의 합이라 [allowanceSamples] 를 넘을 수 있다 — 진행 중인 회의는
 * 끝까지 녹음하고(시작할 때만 검사한다) 오디오는 이미 영속됐으므로 사실로 남긴다.
 */
class UsagePeriod private constructor(
    val id: String?,
    val subscriptionId: String,
    val grantId: String,
    val allowanceSamples: Long?,
    usedSamples: Long,
    reservedSamples: Long,
) {
    var usedSamples: Long = usedSamples
        private set
    var reservedSamples: Long = reservedSamples
        private set

    init {
        require((allowanceSamples ?: 0) >= 0 && usedSamples >= 0 && reservedSamples >= 0)
    }

    val unlimited: Boolean get() = allowanceSamples == null

    /** 무제한이면 null 이다. */
    val remainingSamples: Long?
        get() = allowanceSamples?.let { (it - usedSamples - reservedSamples).coerceAtLeast(0) }

    /** 잔여 안에서 [upTo] 까지 잡는다. 잡은 양을 돌려주고, 잔여가 0 이면 0 이다. 잠근 행에서만 부른다. 무제한 기간은 예약하지 않는다. */
    fun reserve(upTo: Long): Long {
        require(upTo > 0)
        val remaining = checkNotNull(remainingSamples) { "무제한 기간은 예약하지 않습니다: usagePeriodId=$id" }
        val reserved = minOf(remaining, upTo)
        reservedSamples += reserved
        return reserved
    }

    /** 세션 정산을 옮긴다 — 실제 길이의 차분을 더하고 그 세션의 남은 예약을 푼다. */
    fun apply(settlement: UsageSettlement) {
        usedSamples += settlement.countedDelta
        reservedSamples -= settlement.releasedSamples
        check(reservedSamples >= 0) { "예약 합계가 음수가 됩니다: usagePeriodId=$id" }
    }

    companion object {
        fun open(subscriptionId: String, grantId: String, allowanceSamples: Long?): UsagePeriod =
            UsagePeriod(null, subscriptionId, grantId, allowanceSamples, 0, 0)

        fun restore(
            id: String,
            subscriptionId: String,
            grantId: String,
            allowanceSamples: Long?,
            usedSamples: Long,
            reservedSamples: Long,
        ): UsagePeriod = UsagePeriod(id, subscriptionId, grantId, allowanceSamples, usedSamples, reservedSamples)
    }
}

enum class UsageSessionStatus { RESERVED, SETTLED, RELEASED }

/** 세션 정산 한 번이 기간 잔고에 옮길 값. 둘 다 0 이면 할 일이 없다(같은 값 재호출). */
data class UsageSettlement(val countedDelta: Long, val releasedSamples: Long) {
    val isNoop: Boolean get() = countedDelta == 0L && releasedSamples == 0L
}

/**
 * 전사 세션 하나의 사용 기록(`billing_usage_sessions`). 원장과 예약을 겸하고 세션 id 가 키다(호출자가 id 를 정한다).
 * [countedSamples] 는 절댓값이고 줄지 않는다 — 같은 값 재호출·재봉인·낡은 호출이 이중 차감을 만들 수 없다. 기간은 시작 때 정해지고 바뀌지 않는다.
 */
class UsageSession private constructor(
    val sessionId: String,
    val workspaceId: String,
    val usagePeriodId: String,
    reservedSamples: Long,
    countedSamples: Long,
    status: UsageSessionStatus,
    val createdAt: Instant?,
) {
    var reservedSamples: Long = reservedSamples
        private set
    var countedSamples: Long = countedSamples
        private set
    var status: UsageSessionStatus = status
        private set

    init {
        require(reservedSamples >= 0 && countedSamples >= 0)
        require(status == UsageSessionStatus.RESERVED || reservedSamples == 0L)
    }

    /** 봉인 값 [audioSamples] 로 센다. 늘어난 만큼만 차분이고, 남은 예약은 푼다. */
    fun settle(audioSamples: Long): UsageSettlement {
        require(audioSamples >= 0)
        val delta = (audioSamples - countedSamples).coerceAtLeast(0)
        val released = reservedSamples
        countedSamples += delta
        reservedSamples = 0
        status = UsageSessionStatus.SETTLED
        return UsageSettlement(delta, released)
    }

    /** 오디오 없이 닫힌 세션의 예약을 푼다. 이미 정산됐으면 할 일이 없다. */
    fun release(): UsageSettlement {
        if (status != UsageSessionStatus.RESERVED) return UsageSettlement(0, 0)
        val released = reservedSamples
        reservedSamples = 0
        status = UsageSessionStatus.RELEASED
        return UsageSettlement(0, released)
    }

    companion object {
        fun reserve(
            sessionId: String,
            workspaceId: String,
            usagePeriodId: String,
            reservedSamples: Long,
        ): UsageSession =
            UsageSession(sessionId, workspaceId, usagePeriodId, reservedSamples, 0, UsageSessionStatus.RESERVED, null)

        fun restore(
            sessionId: String,
            workspaceId: String,
            usagePeriodId: String,
            reservedSamples: Long,
            countedSamples: Long,
            status: UsageSessionStatus,
            createdAt: Instant,
        ): UsageSession =
            UsageSession(sessionId, workspaceId, usagePeriodId, reservedSamples, countedSamples, status, createdAt)
    }
}
