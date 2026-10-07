package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import tools.jackson.module.kotlin.jacksonObjectMapper

class TranscriptTokenTest :
    DescribeSpec({
        val token = TranscriptToken("안녕", 100, 400, true, 0.9, "ko", mapOf("speaker" to "2"))

        describe("토큰은") {
            it("extra 를 tokens 열에 다른 필드와 같은 층으로 쓴다") {
                val json = jacksonObjectMapper().writeValueAsString(token)

                json shouldContain "\"speaker\":\"2\""
                json shouldContain "\"startMs\":100"
                json shouldNotContain "extra"
            }

            it("회의 축으로 옮겨도 extra 를 잃지 않는다") {
                token.onMeetingAxis { it + 1_000 }.extra shouldBe mapOf("speaker" to "2")
            }
        }
    })
