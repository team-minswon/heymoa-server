package com.heymoa.shared.infra

import com.heymoa.shared.domain.BillingProvider
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 결제 설정(PRO-75). 가격·제공량은 **시험 fixture** 이고 판매 정책이 아니다. 상품명·정책 판·동의 판의 기본값도 시험 이름이고, 운영 값은
 * `application.yml` prod 문서가 덮는다(`PRO_MONTHLY_V1`·`BILLING_V1`·`HeyMoa Pro 월 구독`).
 *
 * [enforcedWorkspaceIds] 는 **새로 시작할 수 있는가**만 가른다(기본 공급자의 계약 범위와 함께 `BillingProviderRegistry.sellable` 이 되어
 * 구매 시작·녹음 시작의 사용량 대상·조회의 `enforced` 를 정한다). 이미 생긴 행은
 * 목록과 무관하게 끝까지 처리한다. 세 상태다 — 빈 값: 결제 기능이 꺼진 것이라 worker tick 이 SQL 없이 끝난다(기본값, 「비면 전체」가 아니다) /
 * 공간 id 목록: 그 공간만 / [ALL_WORKSPACES] 하나: 모든 공간(판매 개시). `*` 와 id 를 섞으면 뜻이 모호해 기동을 거절한다.
 * 새 contract 의 PG 는 [defaultProvider] 로 서버가 정한다.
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
    /** tick 하나가 집는 행 수 상한. */
    val claimBatchSize: Int = 10,
    val tick: Tick = Tick(),
    /**
     * 유료 기간이 끝난 뒤 갱신 tick 이 갱신 회차를 열기 전의 틈을 갱신 대기와 같게 보는 시간. 이보다 오래 회차가 안 열리면(tick 이 멈춤)
     * Free 로 보인다 — 돈을 받지 않은 권한은 끝이 정해져 있다. 갱신 tick 간격보다 짧으면 평소 틈이 Free 로 새어 기동을 거절한다.
     */
    val renewalGap: Duration = Duration.ofMinutes(5),
    val fake: Fake = Fake(),
    val watch: Watch = Watch(),
    /**
     * 문의를 받아 환불을 실행할 수 있는 운영자(사용자 id). 기본은 빈 목록이라 아무도 못 부른다. 공간 멤버일 필요는 없다(운영자는 고객 공간의
     * 멤버가 아니다).
     */
    val operatorUserIds: Set<String> = emptySet(),
    val cardAttempt: CardAttempt = CardAttempt(),
) {
    init {
        require(claimBatchSize > 0 && recoveryClaimLimit > 0) { "billing.claim-batch-size 는 양수여야 합니다: $claimBatchSize" }
        require(!lease.isNegative && !lease.isZero && !setupTtl.isNegative && !setupTtl.isZero)
        require(renewalGap >= tick.renewInterval) { "billing.renewal-gap 은 갱신 tick 간격 이상이어야 합니다" }
        require(ALL_WORKSPACES !in enforcedWorkspaceIds || enforcedWorkspaceIds.size == 1) {
            "billing.enforced-workspace-ids 는 `*` 하나이거나 공간 id 목록이어야 합니다(섞을 수 없습니다)"
        }
    }

    fun enforces(workspaceId: String): Boolean =
        ALL_WORKSPACES in enforcedWorkspaceIds || workspaceId in enforcedWorkspaceIds

    fun isOperator(userId: String): Boolean = userId in operatorUserIds

    /**
     * [claimGeneration] 번째로 집은 뒤 결과를 모를 때 다음 조회까지. 열 배에서 멈춘다.
     * 연속 n 번째 승인 결과 불명 뒤 다음 승인 전송을 쉬는 시간도 이것이다(`ChargeSendPause`, 인자는 연속 횟수).
     */
    fun recheckAfter(claimGeneration: Long): Duration = unknownRecheck.multipliedBy(claimGeneration.coerceIn(1, 10))

    /**
     * 구매할 수 있는 유료 상품(Pro). 녹음은 무제한이라 제공량 설정이 없다(지급·plan snapshot 의 제공량이 null).
     * [code] 는 상품 코드(버전 없음)이고 상품 버전은 [policyVersion] 이다 — 등록 요청의 `expectedProductVersion` 은 [policyVersion] 과 비교한다.
     */
    data class Plan(
        val code: String = "PRO",
        val policyVersion: String = "TEST_MONTHLY_V1",
        val amountKrw: Long = 24_900,
        val orderName: String = "HeyMoa 월 구독(시험)",
    ) {
        init {
            require(amountKrw > 0) { "billing.plan 금액은 양수여야 합니다" }
        }
    }

    /**
     * Free 는 달력월(Asia/Seoul)마다 [recordingAllowanceMinutes] 를 준다. [code] 는 Free 의 상품 코드다.
     * 기본값은 제품 결정(공간당 월 20시간, 인원 제한 없음)이다.
     */
    data class Free(
        val code: String = "FREE",
        val recordingAllowanceMinutes: Long = 1_200,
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
     * 독립 프로세스 fake PG 어댑터의 스위치. [enabled] 일 때만 어댑터 빈이 생긴다(접속값·상점은 api 의 `FakePgProperties`). fake 는 실제 PG 의 계약을 증명하지 않는다.
     */
    data class Fake(val enabled: Boolean = false)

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

    /**
     * 카드 제출 시도 상한(APP-1600, card testing 방어). PG 발급 호출까지 간 제출만 센다(입력 오류 400·진행 중 409 는 세지 않는다).
     * 사용자와 공간 둘 중 하나라도 넘으면 PG 를 부르지 않고 429 다.
     */
    data class CardAttempt(
        val perUser: Int = 5,
        val userWindow: Duration = Duration.ofMinutes(10),
        val perWorkspace: Int = 10,
        val workspaceWindow: Duration = Duration.ofHours(1),
    ) {
        init {
            require(perUser > 0 && perWorkspace > 0 && !userWindow.isNegative && !userWindow.isZero) {
                "billing.card-attempt.* 는 양수여야 합니다"
            }
            require(!workspaceWindow.isNegative && !workspaceWindow.isZero) {
                "billing.card-attempt.workspace-window 는 양수여야 합니다"
            }
        }
    }

    companion object {
        /** 집행 목록의 「전체 공간」 값. */
        const val ALL_WORKSPACES = "*"
    }
}
