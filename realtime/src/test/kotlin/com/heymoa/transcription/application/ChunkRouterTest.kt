package com.heymoa.transcription.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class ChunkRouterTest :
    DescribeSpec({
        describe("확정 지연을 재는 조각은") {
            val arrivals = listOf(Arrival(100, 10), Arrival(200, 20), Arrival(300, 30))

            withData(
                nameFn = { (endedAtMs, _) -> "발화 끝 ${endedAtMs}ms" },
                100L to 10L,
                150L to 20L,
                300L to 30L,
                301L to null,
            ) { (endedAtMs, arrivedAt) -> arrivedAtNanos(arrivals, endedAtMs) { it } shouldBe arrivedAt }
        }
    })
