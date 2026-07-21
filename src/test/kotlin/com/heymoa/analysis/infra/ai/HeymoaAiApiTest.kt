package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.web.client.RestClient
import java.net.URI

class HeymoaAiApiTest {
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val properties = AnalysisProperties(
        AnalysisProperties.AiProperties(
            baseUrl = URI("http://ai.test"),
            callbackBaseUrl = URI("http://server.test"),
        ),
    )
    private val api = HeymoaAiApiConfig().heymoaAiApi(builder, properties)

    @Test
    fun `계약 필드로 분석 생성을 호출하고 202 응답을 파싱한다`() {
        server.expect(requestTo("http://ai.test/internal/v1/analyses"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(jsonPath("$.analysisId").value("0K9GVJT2C4Q1Z"))
            .andExpect(jsonPath("$.noteId").value("0HZX2K7M9Q4AB"))
            .andExpect(
                jsonPath("$.callbackUrl").value("http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z"),
            )
            .andExpect(jsonPath("$.segments[0].text").value("안건 공유"))
            .andExpect(jsonPath("$.segments[0].startMs").value(0))
            .andExpect(jsonPath("$.segments[0].endMs").value(1200))
            .andRespond(
                withStatus(HttpStatus.ACCEPTED)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""{"analysisId":"0K9GVJT2C4Q1Z","status":"ACCEPTED"}"""),
            )

        val response = api.createAnalysis(
            CreateAnalysisApiRequest(
                analysisId = "0K9GVJT2C4Q1Z",
                noteId = "0HZX2K7M9Q4AB",
                callbackUrl = "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z",
                segments = listOf(SegmentPayload(text = "안건 공유", startMs = 0, endMs = 1200)),
            ),
        )

        assertThat(response.analysisId).isEqualTo("0K9GVJT2C4Q1Z")
        server.verify()
    }
}
