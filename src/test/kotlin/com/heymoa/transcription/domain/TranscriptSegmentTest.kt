package com.heymoa.transcription.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe

class TranscriptSegmentTest :
    DescribeSpec({
        describe("확정 전사 구간을 생성하면") {
            it("확정 전사 구간의 시작과 종료 시각을 보존한다") {
                val segment = TranscriptSegment.create("0HZX2K7M9Q4AB", "0HZX2K7M9Q4NT", 1, " 안녕하세요 ", 0, 1_200)
                segment.text shouldBe "안녕하세요"
                segment.startedAtMs shouldBe 0
                segment.endedAtMs shouldBe 1_200
            }

            it("빈 본문과 양수가 아닌 순서를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", "0HZX2K7M9Q4NT", 1, "   ", 0, 10)
                }
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", "0HZX2K7M9Q4NT", 0, "회의", 0, 10)
                }
            }

            it("음수이거나 역전된 구간을 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", "0HZX2K7M9Q4NT", 1, "회의", -1, 10)
                }
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", "0HZX2K7M9Q4NT", 1, "회의", 20, 10)
                }
            }
        }
    })
