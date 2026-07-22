package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain

class ToolCredentialsResultTest :
    DescribeSpec({
        describe("toString은") {
            it("토큰 값을 마스킹하고 provider 키만 노출한다") {
                val result = ToolCredentialsResult(mapOf("linear" to "lin-secret", "github" to "gh-secret"))

                val text = result.toString()

                text shouldContain "linear"
                text shouldContain "MASKED"
                text shouldNotContain "lin-secret"
                text shouldNotContain "gh-secret"
            }
        }
    })
