package com.heymoa.agentchat.application.dto

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class StreamFrameTest :
    DescribeSpec({
        describe("at") {
            it("entry id 의 첫 - 앞이 ms 다") {
                StreamFrame("1735689600000-0", "token", "{}").at shouldBe Instant.ofEpochMilli(1735689600000)
            }

            it("- 뒤의 순번은 안 본다") {
                StreamFrame("1735689600000-17", "token", "{}").at shouldBe Instant.ofEpochMilli(1735689600000)
            }
        }
    })
