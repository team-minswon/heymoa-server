package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 거래 수집 tick 전용 풀. 결제 실행·복구 tick 이 PG 응답을 기다리는 동안 수집이 밀리지 않고, 수집이 그 둘을 밀지 않게. */
const val BILLING_COLLECT_SCHEDULER = "billingCollectScheduler"

/**
 * 거래 대사 수집(APP-1561, `billing.collection.*`). scan 이 없으면 tick 은 「할 일이 있나」 SQL 한 번으로 끝난다.
 * [lease] 는 페이지 하나(조회 + 저장)의 최장 시간보다 넉넉해야 한다 — 짧으면 멀쩡히 도는 작업자의 scan 을 남이 다시 집는다.
 */
@ConfigurationProperties("billing.collection")
data class BillingCollectionProperties(
    /** 한 페이지에 묻는 거래 수. scan 을 만들 때 굳고 조회 조건 지문에 들어간다. */
    val pageLimit: Int = 100,
    val lease: Duration = Duration.ofMinutes(2),
    /** 한 번 집어서 이어 읽는 페이지 수 상한. 넘으면 놓아 주고 다음 tick 이 이어 간다. */
    val pagesPerClaim: Int = 20,
    /** 페이지를 못 읽었을 때 같은 cursor 로 다시 묻기까지. */
    val retryAfter: Duration = Duration.ofMinutes(1),
    /** tick 하나가 집는 scan 수. */
    val claimBatchSize: Int = 5,
    /** tick 하나가 분류하는 staging 행 수. */
    val classifyBatchSize: Int = 100,
    val interval: Duration = Duration.ofMinutes(1),
    /** tick 하나가 적용(PG 단건 조회 + 결과 반영)하는 staging 행 수. */
    val applyBatchSize: Int = 20,
    /** 한 행을 이만큼 집고도(조회 결과 불명·NotFound) 확정하지 못하면 격리하고 시도에 수동 확인을 세운다. */
    val applyLookupLimit: Long = 5,
    /** 조회가 확정하지 못했을 때 다시 보기까지. 집은 횟수만큼 늘린다. */
    val applyRetryAfter: Duration = Duration.ofMinutes(5),
) {
    init {
        require(
            pageLimit > 0 && pagesPerClaim > 0 && claimBatchSize > 0 && classifyBatchSize > 0 && applyBatchSize > 0 &&
                applyLookupLimit > 0,
        ) {
            "billing.collection 의 개수 설정은 양수여야 합니다"
        }
        require(!lease.isNegative && !lease.isZero && !retryAfter.isNegative && !applyRetryAfter.isNegative)
    }
}
