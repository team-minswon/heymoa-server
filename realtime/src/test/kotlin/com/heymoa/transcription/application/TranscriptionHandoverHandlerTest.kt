package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptToken
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import tools.jackson.module.kotlin.jacksonObjectMapper

/** 옛 서버가 자른 자리를 못 남겼을 때 저장된 행만 보고 이음매를 정하는 폴백(APP-1017). */
class TranscriptionHandoverHandlerTest :
    DescribeSpec({
        val objectMapper = jacksonObjectMapper()

        fun handlerWithLatest(tokensJson: String?) = TranscriptionHandoverHandler(
            mockk(),
            mockk<TranscriptSegmentRepository> {
                every { findLatest("S", null) } returns
                    TranscriptSegment.create("S", "N", 1, "종료.", 19_000, 20_000, tokensJson)
            },
            objectMapper,
        )

        fun tokens(extra: Map<String, Any?> = emptyMap()) = objectMapper.writeValueAsString(
            listOf(
                TranscriptToken(" 설명", 18_000, 18_500, true, null, null),
                TranscriptToken("종료.", 19_000, 20_000, true, null, null, extra),
            ),
        )

        describe("저장된 행만 보고 이음매를 정할 때") {
            it("발화 끝으로 닫은 행은 발화 끝이다") {
                val cut = handlerWithLatest(tokens()).lastTranscribed("S", null).shouldNotBeNull()

                cut.cutMs shouldBe 20_000
                cut.tail shouldBe "종료."
                cut.atEnd shouldBe true
            }

            // 길이 상한으로 쪼갠 행의 끝을 발화 끝으로 보면 새 스트림의 발화 끝을 그 행의 끝으로 오인해 이어지는 말을 지운다
            it("길이 상한으로 쪼갠 행은 발화 끝이 아니다") {
                val json = tokens(mapOf(TranscriptToken.CUT_BY_LENGTH to true))

                handlerWithLatest(json).lastTranscribed("S", null).shouldNotBeNull().atEnd shouldBe false
            }

            it("토큰이 없는 행은 발화 끝이다") {
                handlerWithLatest(null).lastTranscribed("S", null).shouldNotBeNull().atEnd shouldBe true
            }

            it("토큰을 못 읽는 행도 발화 끝이다") {
                handlerWithLatest("깨진 JSON").lastTranscribed("S", null).shouldNotBeNull().atEnd shouldBe true
            }
        }
    })
