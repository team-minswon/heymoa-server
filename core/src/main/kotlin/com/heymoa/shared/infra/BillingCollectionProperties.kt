package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 거래 수집 전용 풀. 결제 실행·복구 tick 이 PG 응답을 기다리는 동안 수집이 밀리지 않고, 수집이 그 둘을 밀지 않게. */
const val BILLING_COLLECT_SCHEDULER = "billingCollectScheduler"

/** 거래 대사 분류·적용 tick 전용 풀. 하루 한 번의 긴 수집이 적용 재시도를 붙들지 않게 수집과 나눈다. */
const val BILLING_RECONCILE_SCHEDULER = "billingReconcileScheduler"

/**
 * 거래 대사(APP-1561, `billing.collection.*`). 수집은 [interval] 마다 최근 [lookback] 의 거래 목록을 통째로 읽고(기동 뒤 첫 수집은
 * [initialDelay] 뒤), 분류·적용은 [applyInterval] 마다 돈다. [lease] 는 적용 행 하나(조회 + 결과)의 최장 시간보다 넉넉해야 한다.
 */
@ConfigurationProperties("billing.collection")
data class BillingCollectionProperties(
    /** 한 페이지에 묻는 거래 수. */
    val pageLimit: Int = 100,
    val interval: Duration = Duration.ofDays(1),
    val initialDelay: Duration = Duration.ofMinutes(5),
    /** 수집이 읽는 기간(지금부터 거꾸로). PG 가 이보다 늦게 내놓는 거래는 못 본다. */
    val lookback: Duration = Duration.ofDays(3),
    /** 한 상점의 한 회차가 읽는 페이지 상한. 닿으면 멈추고 ERROR 한 줄. */
    val maxPages: Int = 100,
    val applyInterval: Duration = Duration.ofMinutes(1),
    val lease: Duration = Duration.ofMinutes(2),
    /** tick 하나가 분류하는 staging 행 수. */
    val classifyBatchSize: Int = 100,
    /** tick 하나가 적용(PG 단건 조회 + 결과 반영)하는 staging 행 수. */
    val applyBatchSize: Int = 20,
    /** 한 행을 이만큼 집고도(조회 결과 불명·NotFound) 확정하지 못하면 격리하고 시도에 수동 확인을 세운다. */
    val applyLookupLimit: Long = 5,
    /** 조회가 확정하지 못했을 때 다시 보기까지. 집은 횟수만큼 늘린다. */
    val applyRetryAfter: Duration = Duration.ofMinutes(5),
) {
    init {
        require(pageLimit > 0 && maxPages > 0 && classifyBatchSize > 0 && applyBatchSize > 0 && applyLookupLimit > 0) {
            "billing.collection 의 개수 설정은 양수여야 합니다"
        }
        require(
            !lease.isNegative && !lease.isZero && !lookback.isNegative && !lookback.isZero &&
                !applyRetryAfter.isNegative,
        )
    }
}
