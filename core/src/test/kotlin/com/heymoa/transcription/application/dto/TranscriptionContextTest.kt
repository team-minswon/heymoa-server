package com.heymoa.transcription.application.dto

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class TranscriptionContextTest :
    DescribeSpec({
        describe("용어를 정리하면") {
            it("대소문자·앞뒤 공백을 무시해 앞의 것 하나만 남기고 빈 용어를 뺀다") {
                TranscriptionContext(terms = listOf("MCP", " mcp", "", "핀볼")).capped().terms shouldBe
                    listOf("MCP", "핀볼")
            }

            it("글자 합계 상한을 넘으면 뒤에서부터 자른다") {
                TranscriptionContext(terms = listOf("가나다", "라마", "바사아")).capped(maxChars = 5).terms shouldBe
                    listOf("가나다", "라마")
            }
        }
    })
