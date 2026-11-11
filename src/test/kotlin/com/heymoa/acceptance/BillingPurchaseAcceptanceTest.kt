package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.BillingSteps
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 결제 첫 구매 흐름 — 주문서 → PG 카드 인증 callback → complete → worker tick → 권한. 엔드포인트 하나하나의 계약·오류는
 * `BillingControllerDocsTest`·`BillingReturnControllerApiTest` 가, 발급·승인 분기는 `RunBillingTickServiceIT` 가 이미 본다.
 * 여기서는 그 API 들을 이어 붙였을 때 **구독·권한이 멤버 화면까지** 기대대로 움직이는지를 본다.
 */
class BillingPurchaseAcceptanceTest(private val 결제: BillingSteps, private val pg: ScriptedBillingProvider) :
    AbstractAcceptanceTest() {
    @BeforeEach
    fun PG_장부를_비운다() = pg.reset()

    @Test
    fun `관리자가 주문서를 만들고 카드 인증 callback 뒤 complete 하면 tick 으로 구독이 활성화되고 멤버도 유료 권한을 본다`() {
        val 공간 = 결제.결제_집행_공간을_만든다()
        val 관리자 = 결제.구성원을_만든다(공간, WorkspaceMemberRole.ADMIN)
        val 멤버 = 결제.구성원을_만든다(공간, WorkspaceMemberRole.MEMBER)

        val 등록 = 결제.주문서를_만든다(관리자, 공간)
        결제.카드_인증을_마친다(등록)
        결제.등록을_완료한다(관리자, 공간, 등록).body("data.stage", equalTo("BILLING_KEY"))
        // 실행은 worker 만 한다 — complete 만으로는 승인이 나가지 않는다
        결제.요금제를_조회한다(관리자, 공간).body("data.status", equalTo("FREE"))
        결제.결제_worker_가_돈다()

        결제.등록_상태를_조회한다(관리자, 등록)
            .statusCode(200)
            .body("data.stage", equalTo("COMPLETED"))
            .body("data.originAttempt.status", equalTo("SUCCEEDED"))
            .body("data.provider", equalTo("FAKE"))
            .body("data.planCode", equalTo("PRO"))
        결제.요금제를_조회한다(멤버, 공간)
            .statusCode(200)
            .body("data.status", equalTo("ACTIVE"))
            .body("data.entitlement.kind", equalTo("PAID"))
            .body("data.entitlement.planCode", equalTo("PRO"))
            .body("data.entitlement.recordingAllowanceMinutes", nullValue())
            .body("data.product.recordingAllowanceMinutes", nullValue())
            .body("data.detail", nullValue())
    }

    @Test
    fun `거절된 카드로 구매하면 Free 로 남고 카드를 새로 등록해 다시 구매하면 활성화된다`() {
        val 공간 = 결제.결제_집행_공간을_만든다()
        val 관리자 = 결제.구성원을_만든다(공간, WorkspaceMemberRole.ADMIN)
        결제.다음_승인이_거절되게_한다()

        val 등록 = 결제.주문서를_만든다(관리자, 공간)
        결제.카드_인증을_마친다(등록)
        결제.등록을_완료한다(관리자, 공간, 등록)
        결제.결제_worker_가_돈다()

        결제.등록_상태를_조회한다(관리자, 등록)
            .body("data.status", equalTo("DECLINED"))
            .body("data.allowedActions", contains("START_PURCHASE"))
        결제.요금제를_조회한다(관리자, 공간)
            .body("data.status", equalTo("FREE"))
            .body("data.entitlement.kind", equalTo("FREE"))
            .body("data.allowedActions", hasItem("START_PURCHASE"))
            .body("data.allowedActions", not(hasItem("RETRY_PAYMENT")))
            .body("data.detail.openCycleId", nullValue())

        val 새_등록 = 결제.주문서를_만든다(관리자, 공간)
        결제.카드_인증을_마친다(새_등록)
        결제.등록을_완료한다(관리자, 공간, 새_등록)
        결제.결제_worker_가_돈다()

        결제.요금제를_조회한다(관리자, 공간)
            .body("data.status", equalTo("ACTIVE"))
            .body("data.entitlement.kind", equalTo("PAID"))
            .body("data.entitlement.planCode", equalTo("PRO"))
        결제.등록_상태를_조회한다(관리자, 새_등록).body("data.status", equalTo("COMPLETED"))
    }
}
