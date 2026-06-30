package com.realillust.analysis.infra.client

import com.realillust.analysis.application.dto.ImageAnalysisWorkerRequest
import com.realillust.analysis.application.dto.ImageAnalysisWorkerResponse
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import tools.jackson.databind.ObjectMapper

class ImageAnalysisWorkerRestClientTest :
    DescribeSpec({
        describe("이미지 분석 요청") {
            it("임시 JSON 요청을 HTTP client에 위임한다") {
                val httpClient = mockk<ImageAnalysisWorkerHttpClient>()
                val client = ImageAnalysisWorkerRestClient(httpClient)
                val request = ImageAnalysisWorkerRequest(
                    analysisId = "analysis-id",
                    organizationId = 10L,
                    requestPayload = ObjectMapper().readTree("""{"input":{"kind":"test"}}"""),
                )
                val expected = ImageAnalysisWorkerResponse()

                every {
                    httpClient.analyze(request)
                } returns expected

                val actual = client.analyze(request)

                actual shouldBe expected
                verify(exactly = 1) {
                    httpClient.analyze(request)
                }
            }
        }
    })
