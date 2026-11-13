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

/** Outlook 만 읽는 조건 주석(`<!--[if mso]>`·`<!--[if !mso]><!-->`)을 걷어낸다. 남는 `<!--` 는 새어 나간 템플릿 주석이다. */
fun withoutMsoComments(html: String): String = html
    .replace(Regex("""<!--\[if mso]>.*?<!\[endif]-->""", RegexOption.DOT_MATCHES_ALL), "")
    .replace("<!--[if !mso]><!-->", "")
    .replace("<!--<![endif]-->", "")

/** WCAG 상대 휘도 대비. 푸터·흐린 글씨가 12~13px 이라 AA 기준 4.5 를 본다. */
fun contrast(a: String, b: String): Double {
    fun lum(hex: String) = hex.removePrefix("#").chunked(2).map { it.toInt(16) / 255.0 }
        .map { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        .let { (r, g, bl) -> 0.2126 * r + 0.7152 * g + 0.0722 * bl }
    val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
    return (hi + 0.05) / (lo + 0.05)
}

/**
 * 공통 틀(`templates/email/layout.html`)을 시험용 본문(`layout-probe.html`)으로 그려 본다. 선택 메일(리마인더, I17)은
 * 아직 템플릿이 없어 푸터 두 변형을 레이아웃 수준에서 확인한다.
 */
class MailLayoutTest :
    DescribeSpec({
        val engine = emailTemplateEngine()

        val kindNotice = "일시정지된 회의를 알려 드리는 HeyMoa 메일입니다."
        val settingsUrl = "https://heymoa.app/settings/notifications?utm_source=heymoa&utm_medium=email&utm_campaign=x"
        val afterAction = "종료된 회의에는 이어서 녹음할 수 없습니다."

        fun render(footer: MailFooter, afterAction: String? = null) = engine.process(
            "email/layout-probe",
            MailLayout.context("미리보기", "회의 열기", "https://heymoa.app/x?utm_source=heymoa", footer, afterAction),
        )

        // 로고와 푸터 맨 아래 사이트 줄(APP-1404)은 모든 메일에 있다
        val site = "https://heymoa.app"

        // Outlook 의 VML 버튼은 같은 버튼 링크라 따로 본다
        fun hrefs(html: String) =
            Regex("""href="([^"]*)"""").findAll(withoutMsoComments(html)).map { it.groupValues[1] }.toList()

        describe("필수 메일 푸터") {
            val html = render(MailFooter.Required)

            it("끌 수 없는 안내를 적고 버튼 말고는 링크가 없다 — 설정·수신거부 링크를 두지 않는다") {
                html shouldContain MailLayout.REQUIRED_NOTICE
                html shouldNotContain MailLayout.UNSUBSCRIBE_LABEL
                html shouldNotContain MailLayout.SETTINGS_LABEL
                hrefs(html) shouldBe listOf(site, "https://heymoa.app/x?utm_source=heymoa", site)
            }
        }

        describe("선택 메일 푸터") {
            val html =
                render(MailFooter.Optional("https://api.heymoa.app/v1/unsubscribe?t=tok", settingsUrl, kindNotice))

            it("알림 설정·수신거부 링크를 받은 그대로 렌더한다 — 수신거부에는 UTM 을 붙이지 않는다") {
                html shouldContain MailLayout.UNSUBSCRIBE_LABEL
                html shouldContain MailLayout.SETTINGS_LABEL
                html shouldNotContain MailLayout.REQUIRED_NOTICE
                hrefs(html).map { it.replace("&amp;", "&") } shouldBe listOf(
                    site,
                    "https://heymoa.app/x?utm_source=heymoa",
                    settingsUrl,
                    "https://api.heymoa.app/v1/unsubscribe?t=tok",
                    site,
                )
            }
            it("종류 설명 → 회신 안내 → 수신거부 링크 순서다 — 무슨 메일인지 읽은 뒤에 끄는 링크가 나온다") {
                html.indexOf(kindNotice) shouldBeLessThan html.indexOf(MailLayout.NO_REPLY_NOTICE)
                html.indexOf(MailLayout.NO_REPLY_NOTICE) shouldBeLessThan html.indexOf(MailLayout.SETTINGS_LABEL)
                html.indexOf(MailLayout.SETTINGS_LABEL) shouldBeLessThan html.indexOf(MailLayout.UNSUBSCRIBE_LABEL)
            }
            it("종류 설명은 한 문장만 받는다 — 푸터가 홍보 자리가 되지 않게") {
                shouldThrow<IllegalArgumentException> {
                    MailFooter.Optional("https://u", settingsUrl, "알림 메일입니다. 새 기능도 써 보세요.")
                }
            }
        }

        describe("사람이 시작한 메일 푸터") {
            val footer = MailFooter.OnBehalf(listOf("홍길동님이 보낸 메일입니다.", "회신하면 홍길동님에게 전달됩니다."))
            val html = engine.process("email/layout-probe", MailLayout.context("p", null, null, footer))

            it("보낸 사람·회신 문장만 적고 발신 전용·필수 안내·수신거부가 없다 — 회신을 받고, 외부인이 받을 수 있다") {
                html shouldContain "<span>홍길동님이 보낸 메일입니다.</span><br><span>회신하면 홍길동님에게 전달됩니다.</span>"
                listOf(
                    MailLayout.NO_REPLY_NOTICE,
                    MailLayout.REQUIRED_NOTICE,
                    MailLayout.UNSUBSCRIBE_LABEL,
                    MailLayout.SETTINGS_LABEL,
                )
                    .forEach { html shouldNotContain it }
                MailLayout.textFooter(footer) shouldBe
                    "---\n홍길동님이 보낸 메일입니다.\n회신하면 홍길동님에게 전달됩니다.\n${MailLayout.SITE_LINE}"
            }
            it("버튼 주소가 없으면 버튼을 그리지 않는다 — 첨부만 보내는 회의록 공유") {
                hrefs(html) shouldBe listOf(site, site)
                html shouldNotContain "<v:roundrect"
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
                Regex("""align="center"""").findAll(withoutMsoComments(html)).count() shouldBe 1
                html shouldNotContain "text-align:center"
            }
            it("본문 자리에 종류별 본문이 들어가고 버튼은 하나다") {
                html shouldContain "<p>본문</p>"
                Regex(""">회의 열기</a>""").findAll(html).count() shouldBe 1
                Regex("<v:roundrect").findAll(html).count() shouldBe 1
            }
            it("숨김 미리보기 문구와 다크 모드를 갖는다") {
                html shouldContain """>미리보기</div>"""
                html shouldContain "display:none"
                html shouldContain "@media (prefers-color-scheme: dark)"
                html shouldContain "max-width:600px"
                html shouldContain "border-radius:20px"
            }
            it("템플릿 주석은 본문에 안 실린다 — Outlook 조건 주석만 남는다") {
                withoutMsoComments(html) shouldNotContain "<!--"
                html shouldNotContain "공통 틀"
            }
            it("레이아웃이 읽는 값은 정해진 것뿐이다 — 홍보·재방문 권유 문구를 실을 자리가 없다") {
                val source = checkNotNull(javaClass.classLoader.getResource("templates/email/layout.html")).readText()
                val names = Regex("""\$\{([a-zA-Z]+)""").findAll(source).map { it.groupValues[1] }.toSet()

                names shouldContainExactlyInAnyOrder setOf(
                    "title", "body", "preheader", "actionUrl", "actionLabel", "afterAction",
                    "footerLines", "unsubscribeUrl", "unsubscribeLabel", "settingsUrl", "settingsLabel",
                    // 메일 언어(<html lang>, APP-1509)
                    "lang",
                    // 푸터 문장 반복의 지역 변수
                    "line", "at",
                    // 결제 메일만 넣는 판매자 정보(전자상거래법 표시 사항, APP-1560)와 그 줄 반복의 지역 변수
                    "seller", "row",
                )
            }
        }

        describe("Outlook·다크 모드·줄바꿈") {
            val html = render(MailFooter.Optional("https://api.heymoa.app/u?t=1", settingsUrl, kindNotice), afterAction)

            it("Outlook 은 VML 버튼을 보고, 같은 주소·문구를 이스케이프해 싣는다") {
                val quoted = engine.process(
                    "email/layout-probe",
                    MailLayout.context(
                        "p",
                        "<b>열기</b>",
                        "https://heymoa.app/?t=a\" onclick=\"x()",
                        MailFooter.Required,
                    ),
                )
                html shouldContain """<!--[if mso]><v:roundrect href="https://heymoa.app/x?utm_source=heymoa""""
                quoted shouldContain """<v:roundrect href="https://heymoa.app/?t=a&quot; onclick=&quot;x()""""
                quoted shouldContain "&lt;b&gt;열기&lt;/b&gt;</center>"
            }
            it("나머지 클라이언트는 bgcolor 칸 안의 링크를 버튼으로 본다") {
                html shouldContain """<td class="mail-button" bgcolor="#292524""""
                html shouldContain "mso-padding-alt:0"
            }
            it("Outlook 에서 600 폭을 고스트 테이블로 지킨다") {
                html shouldContain """<!--[if mso]><table role="presentation" width="600" align="center""""
            }
            it("Outlook 에서 한글이 맑은 고딕으로 나온다") {
                html shouldContain "'Malgun Gothic','맑은 고딕',sans-serif"
                html shouldContain "h1{font-family:'Malgun Gothic',Arial,sans-serif !important}"
            }
            it("로고도 본문과 같은 고딕 굵은 글씨다 — 웹폰트가 없는 클라이언트에서 기기 기본 세리프로 바뀌지 않게") {
                val logo = checkNotNull(
                    Regex("<td[^>]*><a href=\"https://heymoa.app\"[^>]*>HeyMoa</a></td>").find(html),
                ).value

                logo shouldContain
                    "font-family:Inter,-apple-system,'Apple SD Gothic Neo','Malgun Gothic','맑은 고딕',sans-serif"
                logo shouldContain "font-weight:700"
                html shouldNotContain "Garamond"
                html shouldNotContain "Georgia"
            }
            it("로고와 푸터 맨 아래 사이트 줄이 heymoa.app 으로 간다") {
                html shouldContain
                    """<br><a href="https://heymoa.app" class="mail-muted" style="color:#6b6560;text-decoration:underline">HeyMoa · heymoa.app</a>"""
                render(MailFooter.Required) shouldContain ">HeyMoa · heymoa.app</a>"
                render(MailFooter.OnBehalf(listOf("앨리스님이 보냈습니다."))) shouldContain ">HeyMoa · heymoa.app</a>"
            }
            it("본문 템플릿이 쓸 다크 모드 클래스(표 선·강조 상자)가 있다") {
                html shouldContain ".mail-line { border-color:#292524 !important; }"
                html shouldContain ".mail-callout { background:#292524 !important; }"
            }
            it("카드와 푸터가 낱말 단위로 줄을 바꾼다 — style 블록을 버리는 클라이언트를 위해 인라인으로") {
                Regex("word-break:keep-all;overflow-wrap:anywhere").findAll(html).count() shouldBe 2
            }
            it("숨김 미리보기 뒤를 채움 문자로 막는다 — 받은편지함 미리보기에 로고·제목 글자가 붙지 않게") {
                html shouldContain ">미리보기</div>"
                html shouldContain "&#847;&zwnj;&nbsp;".repeat(90)
            }
            it("흐린 글씨가 밝은 바탕에서 AA(4.5:1) 대비를 넘는다") {
                html shouldNotContain "#78716c"
                html shouldContain "color:#6b6560"
                (contrast("#6b6560", "#f5f5f4") >= 4.5) shouldBe true
                (contrast("#6b6560", "#ffffff") >= 4.5) shouldBe true
            }
            it("버튼 색은 DESIGN.md 의 기본 버튼 색이다") {
                html shouldContain "background:#292524;color:#ffffff"
                html shouldNotContain "background:#0c0a09;color"
            }
        }

        describe("평문 푸터") {
            it("필수 메일은 사이트 줄 말고는 링크 없이 안내만 적는다") {
                MailLayout.textFooter(MailFooter.Required).removeSuffix(MailLayout.SITE_LINE) shouldNotContain "http"
            }
            it("선택 메일은 HTML 과 같은 순서로 종류 설명·회신 안내·알림 설정·수신거부 주소를 적는다") {
                MailLayout.textFooter(
                    MailFooter.Optional("https://api.heymoa.app/u?t=1", settingsUrl, kindNotice),
                ) shouldBe
                    "---\n$kindNotice\n${MailLayout.NO_REPLY_NOTICE}\n${MailLayout.SETTINGS_LABEL}: $settingsUrl\n" +
                    "${MailLayout.UNSUBSCRIBE_LABEL}: https://api.heymoa.app/u?t=1\n${MailLayout.SITE_LINE}"
            }
        }
    })
