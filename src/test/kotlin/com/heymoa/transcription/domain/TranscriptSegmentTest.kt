package com.heymoa.transcription.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class TranscriptSegmentTest :
    DescribeSpec({
        describe("확정 전사 구간을 생성하면") {
            it("본문 공백을 제거하고 nullable 타임스탬프를 보존한다") {
                val segment = TranscriptSegment.create("0HZX2K7M9Q4AB", 1, " 안녕하세요 ", null, null)
                segment.text shouldBe "안녕하세요"
                segment.startedAtMs.shouldBeNull()
                segment.endedAtMs.shouldBeNull()
            }

            it("빈 본문과 양수가 아닌 순서를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", 1, "   ", null, null)
                }
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", 0, "회의", null, null)
                }
            }

            it("음수 타임스탬프와 역전된 범위를 거부한다") {
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", 1, "회의", -1, null)
                }
                shouldThrow<IllegalArgumentException> {
                    TranscriptSegment.create("0HZX2K7M9Q4AB", 1, "회의", 20, 10)
                }
            }
        }
    })
