package com.heymoa.billing.infra.email

import com.heymoa.billing.application.PaymentCompletedEmail
import com.heymoa.billing.application.PaymentRefundedEmail
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.shared.domain.Language
import com.heymoa.shared.infra.email.emailTemplateEngine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class BillingPaymentEmailContentsTest :
    DescribeSpec({
        val engine = emailTemplateEngine()
        val completed = PaymentCompletedEmailContent(engine)
        val refunded = PaymentRefundedEmailContent(engine)
        // KST 11월 13일(금) 오후 4시 20분
        val paidAt = Instant.parse("2026-11-13T07:20:00Z")
        val billingUrl = "https://heymoa.app/settings/payments?utm_source=heymoa"
        fun paid(
            testPayment: Boolean = false,
            nextChargeAt: Instant? = Instant.parse("2026-12-13T07:20:00Z"),
            language: Language = Language.KO,
        ) = PaymentCompletedEmail(
            attemptId = "A",
            to = "payer@example.com",
            workspaceName = "결제팀",
            productName = "HeyMoa 월 구독",
            amountKrw = 24_900,
            paidAt = paidAt,
            period = BillingPeriod(paidAt, Instant.parse("2026-12-13T07:20:00Z")),
            nextChargeAt = nextChargeAt,
            cardLabel = "신한카드 4111********1111",
            receiptUrl = "https://pg.example.com/receipt/1",
            testPayment = testPayment,
            billingUrl = billingUrl,
            termsUrl = "https://heymoa.app/terms#section-13",
            language = language,
        )
        fun refund(outcome: PaymentRefundedEmail.Outcome?, language: Language = Language.KO) = PaymentRefundedEmail(
            refundId = "R",
            to = "payer@example.com",
            workspaceName = "결제팀",
            amountKrw = 24_900,
            refundedAt = Instant.parse("2026-11-14T01:00:00Z"),
            paidAt = paidAt,
            outcome = outcome,
            testPayment = false,
            billingUrl = billingUrl,
            language = language,
        )

        describe("결제 완료") {
            it("금액·일시·기간·다음 결제일·가린 카드·영수증·환불 안내·약관·결제 내역 링크를 싣는다") {
                completed.subject() shouldBe "[HeyMoa] Pro 결제가 완료되었습니다"
                val html = completed.html(paid())
                val text = completed.text(paid())
                listOf(html, text).forEach {
                    it shouldContain "24,900원(부가세 포함)"
                    it shouldContain "11월 13일(금) 오후 4시 20분"
                    it shouldContain "11월 13일(금) ~ 12월 13일(일)"
                    it shouldContain "신한카드 4111********1111"
                    it shouldContain "https://pg.example.com/receipt/1"
                    it shouldContain "https://heymoa.app/terms#section-13"
                    it shouldContain "https://heymoa.app/settings/payments"
                    it shouldContain "내 결제 내역 보기"
                    it shouldContain "20시간 이하"
                    it shouldContain "자동으로 결제됩니다"
                    it shouldNotContain "시험 결제"
                }
                text shouldContain "다음 결제 예정일: 12월 13일(일)"
            }

            it("시험 결제면 실제로 청구되지 않는다는 한 줄을 넣는다") {
                completed.text(paid(testPayment = true)) shouldContain "시험 결제라 실제로 청구되지 않습니다."
                completed.html(paid(testPayment = true)) shouldContain "시험 결제라 실제로 청구되지 않습니다."
            }

            it("해지 예약이면 다음 결제 예정일과 자동 결제 안내를 그리지 않는다") {
                val text = completed.text(paid(nextChargeAt = null))
                text shouldNotContain "다음 결제 예정일"
                text shouldNotContain "자동으로 결제됩니다"
            }

            it("영어 메일은 같은 사실을 영어로 싣는다") {
                val text = completed.text(paid(testPayment = true, language = Language.EN))
                completed.subject(Language.EN) shouldBe "[HeyMoa] Your Pro payment is complete"
                text shouldContain "KRW 24,900 (VAT included)"
                text shouldContain "Fri, Nov 13, 4:20 PM KST"
                text shouldContain "This is a test payment, so you were not actually charged."
                text shouldContain "20 hours or less"
            }
        }

        describe("환불 완료") {
            it("금액·환불 일시·원 결제 일시·카드사 반영 안내를 싣고 날수를 단정하지 않는다") {
                refunded.subject() shouldBe "[HeyMoa] 환불이 완료되었습니다"
                val text = refunded.text(refund(null))
                text shouldContain "환불 금액: 24,900원"
                text shouldContain "환불 일시: 11월 14일(토) 오전 10시"
                text shouldContain "원 결제 일시: 11월 13일(금) 오후 4시 20분"
                text shouldContain "며칠 걸릴 수 있습니다"
                text shouldNotContain "Pro 이용이 종료"
                text shouldNotContain "전액 취소"
                refunded.html(refund(null)) shouldContain "https://heymoa.app/settings/payments"
            }

            it("끝 문장은 Pro 종료와 자동 전액 취소 두 갈래다") {
                refunded.text(refund(PaymentRefundedEmail.Outcome.PRO_ENDED)) shouldContain
                    "이 환불로 Pro 이용이 종료되었습니다."
                refunded.html(refund(PaymentRefundedEmail.Outcome.AUTO_CANCELED)) shouldContain
                    "결제를 Pro 이용에 반영할 수 없어 전액 취소했습니다."
                refunded.text(refund(PaymentRefundedEmail.Outcome.AUTO_CANCELED, Language.EN)) shouldContain
                    "We couldn't apply this payment to Pro, so we canceled it in full."
            }
        }
    })
