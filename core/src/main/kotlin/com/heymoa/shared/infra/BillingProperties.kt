package com.heymoa.shared.infra

import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 결제 설정(PRO-75). 가격·제공량은 **시험 fixture** 이고 판매 정책이 아니다.
 *
 * [enforcedWorkspaceIds] 는 **새로 시작할 수 있는가**만 가른다(명령의 집행 검사·녹음 시작의 사용량 대상·조회의 `enforced`). 이미 생긴 행은
 * 목록과 무관하게 끝까지 처리한다. 목록이 통째로 비면 결제 기능이 꺼진 것이라 worker tick 이 SQL 없이 끝난다 — 기본값이 빈 목록이라 운영에서
 * 아무 공간도 바뀌지 않는다(다른 허용 목록과 달리 「비면 전체」가 아니다). 새 contract 의 PG 는 [defaultProvider] 로 서버가 정한다.
 */
@ConfigurationProperties("billing")
data class BillingProperties(
    val enforcedWorkspaceIds: Set<String> = emptySet(),
    val defaultProvider: BillingProvider = BillingProvider.FAKE,
    val plan: Plan = Plan(),
    val free: Free = Free(),
    /** 주문서 동의 문구의 버전. 동의 snapshot 에 같이 굳는다. */
    val agreementVersion: String = "BILLING_TEST_V1",
    /** 시작 전(CREATED·AUTHORIZED) 등록이 만료되기까지. 지나면 복구 tick 이 슬롯을 비운다. */
    val setupTtl: Duration = Duration.ofMinutes(30),
    /** 작업자 리스. 외부 호출 한 번의 최장 시간보다 넉넉해야 멀쩡히 도는 호출을 남이 다시 집지 않는다. */
    val lease: Duration = Duration.ofMinutes(2),
    /** 결과 불명 뒤 다시 조회하기까지. 집은 횟수만큼 늘린다([recheckAfter]). */
    val unknownRecheck: Duration = Duration.ofMinutes(1),
    /** 한 시도를 이만큼 집고도 결과를 모르면 수동 확인을 세운다. 슬롯은 그대로 둔다. */
    val recoveryClaimLimit: Long = 20,
    /**
     * 갱신 승인이 확정 거절된 뒤(PAST_DUE) 권한을 유지하는 기간. 예정 기간 시작(= 이전 기간 끝)부터 센다. 지나면 갱신 cycle 은 ABANDONED,
     * 구독은 ENDED/UNPAID 가 되고 권한은 Free 로 돌아간다. **정책 미정** — 잠정 기본 7일(APP-1559).
     */
    val pastDueGrace: Duration = Duration.ofDays(7),
    /** tick 하나가 집는 행 수 상한. */
    val claimBatchSize: Int = 10,
    val tick: Tick = Tick(),
    val fake: Fake = Fake(),
    val refund: Refund = Refund(),
    val watch: Watch = Watch(),
) {
    init {
        require(claimBatchSize > 0 && recoveryClaimLimit > 0) { "billing.claim-batch-size 는 양수여야 합니다: $claimBatchSize" }
        require(!lease.isNegative && !lease.isZero && !setupTtl.isNegative && !setupTtl.isZero)
        require(!pastDueGrace.isNegative && !pastDueGrace.isZero) { "billing.past-due-grace 는 양수여야 합니다" }
    }

    fun enforces(workspaceId: String): Boolean = workspaceId in enforcedWorkspaceIds

    /** [claimGeneration] 번째로 집은 뒤 결과를 모를 때 다음 조회까지. 열 배에서 멈춘다. */
    fun recheckAfter(claimGeneration: Long): Duration = unknownRecheck.multipliedBy(claimGeneration.coerceIn(1, 10))

    /**
     * 구매할 수 있는 유료 상품(Pro). 녹음은 무제한이라 제공량 설정이 없다(지급·plan snapshot 의 제공량이 null).
     * [code] 는 상품 코드(버전 없음)이고 상품 버전은 [policyVersion] 이다 — 등록 요청의 `expectedProductVersion` 은 [policyVersion] 과 비교한다.
     */
    data class Plan(
        val code: String = "PRO",
        val policyVersion: String = "TEST_MONTHLY_V1",
        val amountKrw: Long = 9_900,
        val orderName: String = "HeyMoa 월 구독(시험)",
    ) {
        init {
            require(amountKrw > 0) { "billing.plan 금액은 양수여야 합니다" }
        }
    }

    /**
     * Free 는 달력월(Asia/Seoul)마다 [recordingAllowanceMinutes] 를 준다. [code] 는 Free 의 상품 코드다.
     * 기본값은 제품 결정(공간당 월 30시간, 인원 제한 없음)이다.
     */
    data class Free(
        val code: String = "FREE",
        val recordingAllowanceMinutes: Long = 1_800,
        val policyVersion: String = "FREE_V1",
    )

    data class Tick(
        /** 예정 시각이 된 발급 대기 setup·PENDING attempt 실행. */
        val executeInterval: Duration = Duration.ofSeconds(5),
        /** 리스가 지난 PROCESSING·UNKNOWN 조회 복구. 끝에서 만료된 시작 전 setup 도 닫는다. */
        val recoverInterval: Duration = Duration.ofSeconds(30),
        /** 유료 기간이 끝난 구독의 갱신 예약(APP-1559). */
        val renewInterval: Duration = Duration.ofMinutes(1),
    )

    /**
     * 독립 프로세스 fake PG 어댑터의 스위치. [enabled] 일 때만 어댑터 빈이 생긴다(접속값·상점은 api 의 `FakePgProperties`). fake 는 실제 PG 의 재시도 계약을 증명하지 않는다.
     */
    data class Fake(val enabled: Boolean = false, val mutationRetryWindow: Duration = Duration.ofDays(14))

    /**
     * 사용자 전액 환불을 받는 조건(APP-1559). 결제(승인 완료) 뒤 [window] 안이고, 그 결제 기간의 봉인된 녹음이
     * [maxUsage] 이하일 때만 받는다. **정책 미정** — 잠정 기본 7일·60분.
     */
    data class Refund(val window: Duration = Duration.ofDays(7), val maxUsage: Duration = Duration.ofMinutes(60)) {
        init {
            require(!window.isNegative && !maxUsage.isNegative) { "billing.refund.* 는 음수일 수 없습니다" }
        }
    }

    /**
     * 결제 이상 감시(APP-1575). 예정 시각·리스가 [staleAfter] 넘게 지난 일을 밀린 것으로 센다. 같은 건수의 ERROR 는 인스턴스마다 [repeatEvery] 에
     * 한 번이다. 상품 버전 변경으로 끝난 구독은 [policyEndedWithin] 안의 것만 센다.
     */
    data class Watch(
        val staleAfter: Duration = Duration.ofMinutes(15),
        val repeatEvery: Duration = Duration.ofHours(1),
        val policyEndedWithin: Duration = Duration.ofHours(24),
    ) {
        init {
            val positive = !staleAfter.isNegative && !staleAfter.isZero
            require(positive && !repeatEvery.isNegative && !policyEndedWithin.isNegative) {
                "billing.watch.* 는 양수여야 합니다"
            }
        }
    }
}
