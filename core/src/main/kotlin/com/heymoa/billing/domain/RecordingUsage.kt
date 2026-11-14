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
 * 이 지급 기간의 녹음 제공량(샘플). **null 이면 무제한이고, 무제한 판정은 여기 하나다** — 지급의 제공량이 null 이면(유료 상품이 그렇게
 * 준다) 무제한이다. 사용량 기간의 `allowance_samples` NULL([UsagePeriod.unlimited])도 이 값에서 나온다. 출처 종류(PAID)로 판정하지 않는다.
 */
fun EntitlementGrant.recordingAllowanceSamples(): Long? = recordingAllowanceMs?.let(RecordingSamples::ofMillis)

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
 * 한도를 보지 않고 사용 합계만 센다(표시용). [usedSamples] 는 봉인된 실제 길이의 합이라 [allowanceSamples] 를 넘을 수 있다 — 진행 중인 회의는
 * 끝까지 녹음하고(시작할 때만 검사한다) 오디오는 이미 영속됐으므로 사실로 남긴다.
 */
class UsagePeriod private constructor(
    val id: String?,
    val subscriptionId: String,
    val grantId: String,
    val allowanceSamples: Long?,
    usedSamples: Long,
) {
    var usedSamples: Long = usedSamples
        private set

    init {
        require((allowanceSamples ?: 0) >= 0 && usedSamples >= 0)
    }

    val unlimited: Boolean get() = allowanceSamples == null

    /** 무제한이면 null 이다. */
    val remainingSamples: Long?
        get() = allowanceSamples?.let { (it - usedSamples).coerceAtLeast(0) }

    /**
     * 새 녹음을 시작해도 되는가 — 무제한이거나 봉인된 사용이 제공량 미만이다. 진행 중인 녹음은 세지 않는다: 잔여가 남은 동안 시작한 녹음은
     * 몇 개든 모두 통과하고 끝난 뒤 실제 길이가 각자 더해진다. 진행 중 회의를 끝까지 녹음하는 정책이 이미 한도 초과를 허용하므로 막을 기준이 없다.
     */
    val admitsNewRecording: Boolean get() = allowanceSamples == null || usedSamples < allowanceSamples

    /** 세션 정산이 센 차분([UsageSession.settle])을 더한다. */
    fun add(countedDelta: Long) {
        require(countedDelta >= 0)
        usedSamples += countedDelta
    }

    companion object {
        fun open(subscriptionId: String, grantId: String, allowanceSamples: Long?): UsagePeriod =
            UsagePeriod(null, subscriptionId, grantId, allowanceSamples, 0)

        fun restore(
            id: String,
            subscriptionId: String,
            grantId: String,
            allowanceSamples: Long?,
            usedSamples: Long,
        ): UsagePeriod = UsagePeriod(id, subscriptionId, grantId, allowanceSamples, usedSamples)
    }
}

/**
 * 전사 세션 하나의 사용 기록(`billing_usage_sessions`). 세션 id 가 키다(호출자가 id 를 정한다). 기간은 시작 때 정해지고 바뀌지 않는다.
 * [countedSamples] 는 절댓값이고 줄지 않는다 — 같은 값 재호출·재봉인·재부착 뒤 봉인·낡은 호출이 이중 차감을 만들 수 없다.
 */
class UsageSession private constructor(
    val sessionId: String,
    val workspaceId: String,
    val usagePeriodId: String,
    countedSamples: Long,
    val createdAt: Instant?,
) {
    var countedSamples: Long = countedSamples
        private set

    init {
        require(countedSamples >= 0)
    }

    /** 봉인 값 [audioSamples] 로 센다. 늘어난 만큼만 차분으로 돌려주고, 같거나 작으면 0 이다. */
    fun settle(audioSamples: Long): Long {
        require(audioSamples >= 0)
        val delta = (audioSamples - countedSamples).coerceAtLeast(0)
        countedSamples += delta
        return delta
    }

    companion object {
        fun open(sessionId: String, workspaceId: String, usagePeriodId: String): UsageSession =
            UsageSession(sessionId, workspaceId, usagePeriodId, 0, null)

        fun restore(
            sessionId: String,
            workspaceId: String,
            usagePeriodId: String,
            countedSamples: Long,
            createdAt: Instant,
        ): UsageSession = UsageSession(sessionId, workspaceId, usagePeriodId, countedSamples, createdAt)
    }
}
