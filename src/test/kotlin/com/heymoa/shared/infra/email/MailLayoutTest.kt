package com.heymoa.shared.infra.email

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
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

        fun render(footer: MailFooter) = engine.process(
            "email/layout-probe",
            MailLayout.context("미리보기", "회의 열기", "https://heymoa.app/x?utm_source=heymoa", footer),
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
            val html = render(MailFooter.Optional("https://api.heymoa.app/v1/unsubscribe?t=tok"))

            it("수신거부 링크를 받은 그대로 렌더하고 UTM 을 붙이지 않는다") {
                html shouldContain MailLayout.UNSUBSCRIBE_LABEL
                html shouldNotContain MailLayout.REQUIRED_NOTICE
                hrefs(html) shouldBe
                    listOf("https://heymoa.app/x?utm_source=heymoa", "https://api.heymoa.app/v1/unsubscribe?t=tok")
            }
        }

        describe("틀") {
            val html = render(MailFooter.Required)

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
                    "title", "body", "preheader", "actionUrl", "actionLabel",
                    "unsubscribeUrl", "requiredNotice", "unsubscribeLabel", "noReplyNotice",
                )
            }
        }

        describe("평문 푸터") {
            it("필수 메일은 링크 없이 안내만 적는다") {
                MailLayout.textFooter(MailFooter.Required) shouldNotContain "http"
            }
            it("선택 메일은 수신거부 주소를 그대로 적는다") {
                MailLayout.textFooter(MailFooter.Optional("https://api.heymoa.app/u?t=1")) shouldContain
                    "${MailLayout.UNSUBSCRIBE_LABEL}: https://api.heymoa.app/u?t=1\n"
            }
        }
    })
