package com.heymoa.shared.infra.email

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver

/** 운영에서는 Boot 가 엔진을 만들지만 여기서는 리졸버 설정만 같게 직접 만든다 — Spring 컨텍스트를 한 벌 더 띄우지 않는다. */
fun emailTemplateEngine() = SpringTemplateEngine().apply {
    setTemplateResolver(
        ClassLoaderTemplateResolver().apply {
            prefix = "templates/"
            suffix = ".html"
            characterEncoding = Charsets.UTF_8.name()
        },
    )
}

/**
 * 공통 틀(`templates/email/layout.html`)을 시험용 본문(`layout-probe.html`)으로 그려 본다. 선택 메일(리마인더, I17)은
 * 아직 템플릿이 없어 푸터 두 변형을 레이아웃 수준에서 확인한다.
 */
class MailLayoutTest :
    DescribeSpec({
        val engine = emailTemplateEngine()

        val kindNotice = "중지된 회의를 알려 드리는 HeyMoa 메일입니다."
        val afterAction = "종료된 회의에는 이어서 녹음할 수 없습니다."

        fun render(footer: MailFooter, afterAction: String? = null) = engine.process(
            "email/layout-probe",
            MailLayout.context("미리보기", "회의 열기", "https://heymoa.app/x?utm_source=heymoa", footer, afterAction),
        )

        fun hrefs(html: String) = Regex("""href="([^"]*)"""").findAll(html).map { it.groupValues[1] }.toList()

        describe("필수 메일 푸터") {
            val html = render(MailFooter.Required)

            it("끌 수 없는 안내를 적고 버튼 말고는 링크가 없다 — 설정·수신거부 링크를 두지 않는다") {
                html shouldContain MailLayout.REQUIRED_NOTICE
                html shouldNotContain MailLayout.UNSUBSCRIBE_LABEL
                hrefs(html) shouldBe listOf("https://heymoa.app/x?utm_source=heymoa")
            }
        }

        describe("선택 메일 푸터") {
            val html = render(MailFooter.Optional("https://api.heymoa.app/v1/unsubscribe?t=tok", kindNotice))

            it("수신거부 링크를 받은 그대로 렌더하고 UTM 을 붙이지 않는다") {
                html shouldContain MailLayout.UNSUBSCRIBE_LABEL
                html shouldNotContain MailLayout.REQUIRED_NOTICE
                hrefs(html) shouldBe
                    listOf("https://heymoa.app/x?utm_source=heymoa", "https://api.heymoa.app/v1/unsubscribe?t=tok")
            }
            it("종류 설명 → 회신 안내 → 수신거부 링크 순서다 — 무슨 메일인지 읽은 뒤에 끄는 링크가 나온다") {
                html.indexOf(kindNotice) shouldBeLessThan html.indexOf(MailLayout.NO_REPLY_NOTICE)
                html.indexOf(MailLayout.NO_REPLY_NOTICE) shouldBeLessThan html.indexOf(MailLayout.UNSUBSCRIBE_LABEL)
            }
            it("종류 설명은 한 문장만 받는다 — 푸터가 홍보 자리가 되지 않게") {
                shouldThrow<IllegalArgumentException> {
                    MailFooter.Optional("https://u", "알림 메일입니다. 새 기능도 써 보세요.")
                }
            }
        }

        describe("버튼 아래 한 문장") {
            it("있으면 버튼 뒤에 한 번 그린다") {
                val html = render(MailFooter.Required, afterAction)

                Regex(Regex.escape(afterAction)).findAll(html).count() shouldBe 1
                html.indexOf(">회의 열기</a>") shouldBeLessThan html.indexOf(afterAction)
            }
            it("없으면 자리 자체가 없다") {
                render(MailFooter.Required) shouldNotContain "font-size:13px"
            }
            it("줄바꿈·두 문장·긴 문장은 거절한다 — 홍보 자리가 되지 않게") {
                listOf(
                    "첫 줄입니다.\n둘째 줄입니다.",
                    "종료했습니다. 새 회의를 시작해 보세요!",
                    "가".repeat(MailLayout.SHORT_NOTICE_MAX_LENGTH + 1),
                    " ",
                ).forEach { bad ->
                    shouldThrow<IllegalArgumentException> {
                        MailLayout.context("p", "열기", "https://heymoa.app", MailFooter.Required, bad)
                    }
                }
            }
        }

        describe("틀") {
            val html = render(MailFooter.Required)

            it("전부 왼쪽 정렬이다 — 가운데는 화면 안에서 카드를 놓는 바깥 칸 하나뿐이다") {
                Regex("""align="center"""").findAll(html).count() shouldBe 1
                html shouldNotContain "text-align:center"
            }
            it("본문 자리에 종류별 본문이 들어가고 버튼은 하나다") {
                html shouldContain "<p>본문</p>"
                Regex("border-radius:9999px").findAll(html).count() shouldBe 1
            }
            it("숨김 미리보기 문구와 다크 모드를 갖는다") {
                html shouldContain """>미리보기</div>"""
                html shouldContain "display:none"
                html shouldContain "@media (prefers-color-scheme: dark)"
                html shouldContain "max-width:480px"
                html shouldContain "border-radius:20px"
            }
            it("템플릿 주석은 본문에 안 실린다") {
                html shouldNotContain "<!--"
            }
            it("레이아웃이 읽는 값은 정해진 것뿐이다 — 홍보·재방문 권유 문구를 실을 자리가 없다") {
                val source = checkNotNull(javaClass.classLoader.getResource("templates/email/layout.html")).readText()
                val names = Regex("""\$\{([a-zA-Z]+)""").findAll(source).map { it.groupValues[1] }.toSet()

                names shouldContainExactlyInAnyOrder setOf(
                    "title", "body", "preheader", "actionUrl", "actionLabel", "afterAction",
                    "unsubscribeUrl", "footerKindNotice", "requiredNotice", "unsubscribeLabel", "noReplyNotice",
                )
            }
        }

        describe("평문 푸터") {
            it("필수 메일은 링크 없이 안내만 적는다") {
                MailLayout.textFooter(MailFooter.Required) shouldNotContain "http"
            }
            it("선택 메일은 HTML 과 같은 순서로 종류 설명·회신 안내·수신거부 주소를 적는다") {
                MailLayout.textFooter(MailFooter.Optional("https://api.heymoa.app/u?t=1", kindNotice)) shouldBe
                    "---\n$kindNotice\n${MailLayout.NO_REPLY_NOTICE}\n${MailLayout.UNSUBSCRIBE_LABEL}: https://api.heymoa.app/u?t=1"
            }
        }
    })
