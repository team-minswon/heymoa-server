package com.heymoa.transcription.application.dto

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class TranscriptionContextTest :
    DescribeSpec({
        describe("용어를 정리하면") {
            it("대소문자·앞뒤 공백을 무시해 앞의 것 하나만 남기고 빈 용어를 뺀다") {
                TranscriptionContext(terms = listOf("MCP", " mcp", "", "핀볼")).deduped().terms shouldBe
                    listOf("MCP", "핀볼")
            }
        }

        describe("전체 길이가 상한을 넘으면") {
            val general = listOf("project" to "주간", "topic" to "로드맵", "agenda" to "가".repeat(10))

            it("상한 안이면 그대로 둔다") {
                val context = TranscriptionContext(general, listOf("가나다"), "배경")
                context.capped(maxChars = 1_000) shouldBe context
            }

            it("안건부터 뺀다") {
                val context = TranscriptionContext(general, listOf("가나다"), "배경")
                // key+value: project 9 + topic 8 + terms 3 + text 2 = 22, agenda(16) 포함 38
                context.capped(maxChars = 25) shouldBe
                    TranscriptionContext(general.take(2), listOf("가나다"), "배경")
            }

            it("안건을 빼고도 넘으면 용어를 뒤에서부터 뺀다") {
                val context = TranscriptionContext(general, listOf("가나다", "라마", "바사아"), "배경")
                context.capped(maxChars = 24).terms shouldBe listOf("가나다", "라마")
                context.capped(maxChars = 24).text shouldBe "배경"
            }

            it("용어를 다 빼고도 넘을 때만 배경 끝을 자르고 general 은 건드리지 않는다") {
                val context = TranscriptionContext(general, listOf("가나다"), "가나다라마바사")
                val capped = context.capped(maxChars = 21)
                capped.terms shouldBe emptyList()
                capped.text shouldBe "가나다라"
                capped.general shouldBe general.take(2)
                capped.totalChars shouldBe 21
            }

            it("배경을 서로게이트 쌍 가운데서 자르지 않는다") {
                val context = TranscriptionContext(listOf("project" to "주"), emptyList(), "a😀b")
                // general 8 + 배경에 남길 수 있는 2자 = "a" + 😀 의 앞 절반 → 앞 절반을 버려 "a"
                context.capped(maxChars = 10).text shouldBe "a"
            }

            it("general 만으로 넘치면 뒤의 항목부터 뺀다") {
                val context = TranscriptionContext(
                    listOf("project" to "주간", "participants" to "가".repeat(50)),
                    listOf("용어"),
                    "배경",
                )
                val capped = context.capped(maxChars = 20)
                capped.general shouldBe listOf("project" to "주간")
                capped.terms shouldBe emptyList()
                capped.text shouldBe null
            }

            it("배경이 모자라면 null 로 둔다") {
                val context = TranscriptionContext(general.take(2), emptyList(), "배경")
                context.capped(maxChars = 17).text shouldBe null
            }
        }
    })
