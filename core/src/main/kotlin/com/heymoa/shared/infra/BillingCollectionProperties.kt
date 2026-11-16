package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 거래 수집 전용 풀. 결제 실행·복구 tick 이 PG 응답을 기다리는 동안 수집이 밀리지 않고, 수집이 그 둘을 밀지 않게. */
const val BILLING_COLLECT_SCHEDULER = "billingCollectScheduler"

/** 거래 대사 분류·적용 tick 전용 풀. 하루 한 번의 긴 수집이 적용 재시도를 붙들지 않게 수집과 나눈다. */
const val BILLING_RECONCILE_SCHEDULER = "billingReconcileScheduler"

/**
 * 거래 대사(APP-1561, `billing.collection.*`). 수집은 매일 `billing.collection.cron`(한국 시간, 기본 04:00)에 어제부터 [days] 일의 거래 목록을
 * 날마다 통째로 읽고(기동 직후 회차는 없다, 인스턴스마다 같은 시각에 한 번씩 읽는다), 분류·적용은 `billing.collection.apply-interval` 마다 돈다.
 * 그 둘의 기본값은 `BillingCollectionScheduler` 의 자리표시자가 갖는다. [lease] 는 적용 행 하나(조회 + 결과)의 최장 시간보다 넉넉해야 한다.
 */
@ConfigurationProperties("billing.collection")
data class BillingCollectionProperties(
    /** 수집이 읽는 닫힌 날 수(어제부터 거꾸로, 한국 날짜). 이보다 늦게 목록에 오는 거래는 못 보고, 한 번도 다 읽지 못한 채 밀려난 날은 ERROR 로 알린다. */
    val days: Int = 3,
    val lease: Duration = Duration.ofMinutes(2),
    /** tick 하나가 분류하는 staging 행 수. */
    val classifyBatchSize: Int = 100,
    /** tick 하나가 적용(PG 단건 조회 + 결과 반영)하는 staging 행 수. */
    val applyBatchSize: Int = 20,
    /** 한 행을 이만큼 집고도(조회 결과 불명·NotFound) 확정하지 못하면 격리하고 시도에 수동 확인을 세운다. */
    val applyLookupLimit: Long = 5,
    /** 조회가 확정하지 못했을 때 다시 보기까지. 집은 횟수만큼 늘린다. */
    val applyRetryAfter: Duration = Duration.ofMinutes(5),
    /**
     * 반대 방향 대사(우리 승인·환불의 짝이 목록에 없는지 보기)가 제외하는 최근 시간. 이보다 가까운 건은 PG 목록에 아직 안 올랐을 수 있어
     * 후보로 삼지 않는다. 다음 수집이 같은 날을 다시 읽을 때(창 안) 본다.
     */
    val listLagGrace: Duration = Duration.ofHours(6),
) {
    init {
        require(days > 0 && classifyBatchSize > 0 && applyBatchSize > 0 && applyLookupLimit > 0) {
            "billing.collection 의 개수 설정은 양수여야 합니다"
        }
        require(
            !lease.isNegative && !lease.isZero && !applyRetryAfter.isNegative && !listLagGrace.isNegative,
        )
    }
}
