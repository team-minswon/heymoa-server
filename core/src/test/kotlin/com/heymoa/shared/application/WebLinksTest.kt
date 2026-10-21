package com.heymoa.shared.application

import com.heymoa.shared.domain.MailKind
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain

class WebLinksTest :
    DescribeSpec({
        describe("메일 앱 링크의 UTM") {
            it("고정 값 셋을 붙이고 utm_campaign 은 메일 종류를 하이픈으로 쓴다") {
                val url = WebLinks.fromMail(
                    WebLinks.note("https://heymoa.app", "0HZXEC1MK6P2A", "0HZXEC1MK6P2B"),
                    MailKind.NOTE_RESULT,
                )

                url shouldBe "https://heymoa.app/w/0HZXEC1MK6P2A/notes/0HZXEC1MK6P2B" +
                    "?utm_source=heymoa&utm_medium=email&utm_campaign=note-result"
            }
            it("쿼리에 노트 id·이메일 같은 식별자를 싣지 않는다 — id 는 경로에만 있다") {
                val query = WebLinks.fromMail(
                    WebLinks.note("https://heymoa.app", "0HZXEC1MK6P2A", "0HZXEC1MK6P2B"),
                    MailKind.NOTE_RESULT,
                )
                    .substringAfter('?')

                query shouldNotContain "0HZXEC1MK6P2"
                query shouldNotContain "@"
                query.split('&').map { it.substringBefore('=') } shouldBe
                    listOf("utm_source", "utm_medium", "utm_campaign")
            }
            it("이미 쿼리가 있는 링크에는 & 로 잇는다") {
                WebLinks.fromMail(WebLinks.invite("https://heymoa.app", "abc"), MailKind.INVITATION) shouldBe
                    "https://heymoa.app/invite?token=abc&utm_source=heymoa&utm_medium=email&utm_campaign=invitation"
            }
        }
    })
