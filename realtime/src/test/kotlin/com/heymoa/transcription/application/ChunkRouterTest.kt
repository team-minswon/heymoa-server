package com.heymoa.transcription.application

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class ChunkRouterTest :
    DescribeSpec({
        // 옛 지표는 부착 뒤 경과를 재서 운영에서 1.1시간이 찍혔다. 말이 끝난 소리가 서버에 들어온 뒤 확정 행이 되기까지다.
        // 다음 조각이 망에서 늦게 와도 앞 발화의 지연이 줄어들면 안 된다
        describe("확정 지연을 재는 조각은") {
            // 받은 끝 100ms·200ms·300ms 를 늘린 조각이 10·20·30 에 들어왔다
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
