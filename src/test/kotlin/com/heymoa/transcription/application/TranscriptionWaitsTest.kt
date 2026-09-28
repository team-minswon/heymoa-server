package com.heymoa.transcription.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe
import java.time.Duration

class TranscriptionWaitsTest :
    DescribeSpec({
        describe("드레인이 부착을 기다리는 시한은") {
            val waits = TranscriptionWaits(
                drainSpread = Duration.ofSeconds(3),
                drainEndpoint = Duration.ofSeconds(6),
                flush = Duration.ofSeconds(10),
                providerFinish = Duration.ofSeconds(3),
                handoverAttach = Duration.ofSeconds(5),
                handoverCap = Duration.ofSeconds(16),
            )

            it("흩는 폭에 발화 끝·겹치기 중 긴 쪽과 올리기·업체 마무리를 더한다") {
                waits.drainBudget(Duration.ofSeconds(60)) shouldBe Duration.ofSeconds(3 + 21 + 10 + 3)
            }

            it("발화 끝 기다림이 겹치기보다 길면 발화 끝 기다림을 센다") {
                waits.copy(drainEndpoint = Duration.ofSeconds(30)).drainBudget(Duration.ofSeconds(60)) shouldBe
                    Duration.ofSeconds(3 + 30 + 10 + 3)
            }

            it("남은 시간을 넘지 않는다") {
                waits.drainBudget(Duration.ofSeconds(20)) shouldBe Duration.ofSeconds(20)
            }
        }

        describe("부착마다 기다리는 차례는") {
            val waits = TranscriptionWaits(drainSpread = Duration.ofSeconds(3))

            withData(
                nameFn = { (index, size, _) -> "${size}개 중 ${index}번째" },
                Triple(0, 1, 0L),
                Triple(0, 3, 0L),
                Triple(1, 3, 1_000L),
                Triple(2, 3, 2_000L),
                Triple(3, 4, 2_250L),
            ) { (index, size, spreadMs) -> waits.drainSpreadMs(index, size) shouldBe spreadMs }
        }
    })
