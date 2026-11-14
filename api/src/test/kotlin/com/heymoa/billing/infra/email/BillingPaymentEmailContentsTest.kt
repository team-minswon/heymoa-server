package com.heymoa.billing.infra.email

import com.heymoa.billing.application.PaymentCompletedEmail
import com.heymoa.billing.application.PaymentNotApprovedEmail
import com.heymoa.billing.application.PaymentRefundedEmail
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.shared.domain.Language
import com.heymoa.shared.infra.email.emailTemplateEngine
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.time.Instant

class BillingPaymentEmailContentsTest :
    DescribeSpec({
        val engine = emailTemplateEngine()
        val completed = PaymentCompletedEmailContent(engine)
        val refunded = PaymentRefundedEmailContent(engine)
        val notApproved = PaymentNotApprovedEmailContent(engine)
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

        fun declined(testPayment: Boolean = false, language: Language = Language.KO) = PaymentNotApprovedEmail(
            attemptId = "A",
            to = "payer@example.com",
            workspaceName = "결제팀",
            productName = "HeyMoa 월 구독",
            amountKrw = 24_900,
            testPayment = testPayment,
            billingUrl = billingUrl,
            language = language,
        )

        val sellerValues = listOf(
            "헤이모아",
            "이민형",
            "267-13-02974",
            "부산광역시 연제구 고분로 200, 111동 104호(연산동, 연산엘지아파트)",
            "010-4887-4960",
            "lmh01048874960@gmail.com",
            "team.minswon@gmail.com",
        )

        describe("판매자 정보") {
            it("결제 완료·환불 완료의 HTML·평문 끝에 판매자 정보와 문의 이메일을 싣고 빈 통신판매업 번호는 그리지 않는다") {
                listOf(
                    completed.html(paid()),
                    completed.text(paid()),
                    refunded.html(refund(null)),
                    refunded.text(refund(null)),
                    notApproved.html(declined()),
                    notApproved.text(declined()),
                ).forEach { mail ->
                    sellerValues.forEach { mail shouldContain it }
                    mail shouldContain "판매자 정보"
                    mail shouldContain "결제·환불 문의는 앱의 문의·피드백 또는 team.minswon@gmail.com 으로 보내 주세요."
                    mail shouldNotContain "통신판매업 신고번호"
                }
                completed.text(paid()) shouldContain "\n\n판매자 정보\n상호: 헤이모아\n대표자: 이민형\n"
                refunded.text(refund(null)) shouldContain "전자우편: lmh01048874960@gmail.com\n\n---"
            }

            it("영어 메일은 영어 라벨에 한국어 값을 그대로 싣는다") {
                listOf(
                    completed.html(paid(language = Language.EN)),
                    completed.text(paid(language = Language.EN)),
                    refunded.html(refund(null, Language.EN)),
                    refunded.text(refund(null, Language.EN)),
                    notApproved.html(declined(language = Language.EN)),
                    notApproved.text(declined(language = Language.EN)),
                ).forEach { mail ->
                    sellerValues.forEach { mail shouldContain it }
                    mail shouldContain "Seller information"
                    mail shouldContain "For payment or refund questions, use Help "
                    mail shouldNotContain "Mail-order business report no."
                }
                completed.text(paid(language = Language.EN)) shouldContain "Company: 헤이모아\nRepresentative: 이민형\n"
            }

            it("통신판매업 신고번호가 채워지면 그 줄이 나온다") {
                val seller = BillingMailText.SELLER.let {
                    BillingMailText.Seller(
                        it.name,
                        it.owner,
                        it.registration,
                        "2026-부산연제-0001",
                        it.address,
                        it.phone,
                        it.email,
                    )
                }
                BillingMailText.seller(Language.KO, seller).rows shouldContain ("통신판매업 신고번호" to "2026-부산연제-0001")
            }
        }

        describe("결제 완료") {
            it("금액·일시·기간·다음 결제일·가린 카드·영수증·환불 규정 링크·결제 내역 링크를 싣는다") {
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
                    it shouldContain "환불 규정"
                    it shouldNotContain "20시간 이하"
                    it shouldNotContain "「"
                    it shouldContain "자동으로 결제됩니다"
                    it shouldContain "해지는 결제 관리 화면에서 할 수 있습니다."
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
                text shouldContain "Refund policy: https://heymoa.app/terms#section-13"
                text shouldNotContain "20 hours or less"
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

        describe("결제 미승인") {
            it("워크스페이스·상품·금액과 청구되지 않았다는 안내·다시 결제 안내·명세서 문의 안내·요금제 링크를 싣는다") {
                notApproved.subject() shouldBe "[HeyMoa] 결제가 승인되지 않았습니다"
                val html = notApproved.html(declined())
                val text = notApproved.text(declined())
                listOf(html, text).forEach {
                    it shouldContain "결제가 승인되지 않았습니다"
                    it shouldContain "결제팀"
                    it shouldContain "HeyMoa 월 구독"
                    it shouldContain "24,900원(부가세 포함)"
                    it shouldContain "확인이 지연되던 결제는 승인되지 않았습니다. 요금은 청구되지 않았습니다."
                    it shouldContain "Pro를 시작하려면 카드를 다시 등록해 결제해 주세요."
                    it shouldContain "카드 명세서에 이 결제가 보이면 문의·피드백으로 알려 주세요."
                    it shouldContain "요금제 보기"
                    it shouldContain "https://heymoa.app/settings/payments"
                    it shouldNotContain "시험 결제"
                }
                html shouldContain "요금은 청구되지 않았습니다."
                text shouldContain "워크스페이스: 결제팀\n상품: HeyMoa 월 구독\n금액: 24,900원(부가세 포함)"
            }

            it("시험 결제면 실제로 청구되지 않는다는 한 줄을 넣는다") {
                notApproved.text(declined(testPayment = true)) shouldContain "시험 결제라 실제로 청구되지 않습니다."
                notApproved.html(declined(testPayment = true)) shouldContain "시험 결제라 실제로 청구되지 않습니다."
            }

            it("영어 메일은 같은 사실을 영어로 싣는다") {
                notApproved.subject(Language.EN) shouldBe "[HeyMoa] Your payment was not approved"
                listOf(
                    notApproved.html(declined(language = Language.EN)),
                    notApproved.text(declined(language = Language.EN)),
                ).forEach {
                    it shouldContain "You have not been charged."
                    it shouldContain "The payment we were still confirming was not approved. You have not been charged."
                    it shouldContain "To start Pro, register your card again and pay."
                    it shouldContain "If this payment appears on your card statement, let us know through Help "
                    it shouldContain "View plans"
                    it shouldContain "KRW 24,900 (VAT included)"
                }
                notApproved.text(declined(language = Language.EN)) shouldContain "let us know through Help & feedback."
            }
        }
    })
