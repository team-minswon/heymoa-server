package com.realillust.inspection.infra.client

import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.core.io.ByteArrayResource

class ImageAnalysisWorkerRestClientTest :
    DescribeSpec({
        describe("이미지 분석 요청") {
            it("이미지와 임시 필드를 HTTP client에 위임한다") {
                val httpClient = mockk<ImageAnalysisWorkerHttpClient>()
                val client = ImageAnalysisWorkerRestClient(httpClient)
                val image = object : ByteArrayResource("image".toByteArray()) {
                    override fun getFilename(): String = "sample.png"
                }
                val request = ImageAnalysisWorkerRequest(
                    image = image,
                    temporaryField = "temporary-request",
                )
                val expected = ImageAnalysisWorkerResponse(
                    temporaryField = "temporary-response",
                )

                every {
                    httpClient.analyze(image, "temporary-request")
                } returns expected

                val actual = client.analyze(request)

                actual shouldBe expected
                verify(exactly = 1) {
                    httpClient.analyze(image, "temporary-request")
                }
            }
        }
    })
