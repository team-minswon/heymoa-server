package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.infra.ai.dto.CreateAnalysisApiRequest
import com.heymoa.analysis.infra.ai.dto.SegmentPayload
import com.heymoa.contextclassification.application.dto.AnalysisCandidateEvidenceLink
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.jayway.jsonpath.JsonPath
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.http.client.ClientHttpRequestFactorySettings
import org.springframework.http.HttpMethod
import org.springframework.web.client.RestClient
import java.net.URI

/**
 * heymoa-ai 분석 접수 호출을 **실제 소켓**으로 검증한다.
 *
 * 소켓을 타는 것이 이 테스트의 핵심이다. `MockRestServiceServer`는 요청을 가로채 검증만 하므로
 * HTTP 프로토콜 협상이 일어나지 않고, 따라서 APP-217(h2c 업그레이드로 요청 본문 유실)을 못 잡는다.
 * 그 결함이 프로덕션에서 분석을 10시간 동안 100% 실패시키는 내내 기존 단위 테스트는 통과했다.
 */
class HeymoaAiApiIT {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun api(): HeymoaAiApi {
        val properties = AnalysisProperties(
            AnalysisProperties.AiProperties(
                baseUrl = URI("http://${server.hostName}:${server.port}"),
                callbackBaseUrl = URI("http://server.test"),
            ),
        )
        val factory = HeymoaAiClientConfig().heymoaAiRequestFactory(ClientHttpRequestFactorySettings.defaults())
        return HeymoaAiApiConfig().heymoaAiApi(RestClient.builder(), properties, factory)
    }

    @Test
    fun `계약 필드를 본문에 실어 보내고 202 응답을 파싱한다`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"analysisId":"0K9GVJT2C4Q1Z","status":"ACCEPTED"}"""),
        )

        val response = api().createAnalysis(
            CreateAnalysisApiRequest(
                analysisId = "0K9GVJT2C4Q1Z",
                noteId = "0HZX2K7M9Q4AB",
                callbackUrl = "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z",
                speakerState = "NONE",
                segments = listOf(
                    SegmentPayload(segmentId = "0SEG000000001", text = "안건 공유", startMs = 0, endMs = 1200),
                ),
                candidateLedger = AnalysisCandidateLedger(
                    "a".repeat(64),
                    listOf(
                        AnalysisCandidateLedgerEntry(
                            candidateId = "0K9GVJT2C4Q2B",
                            revision = 9,
                            kind = ContextCandidateKind.DECISION,
                            status = ContextCandidateStatus.OPEN,
                            closeReason = null,
                            content = "목요일에 배포한다",
                            evidenceLinks = listOf(
                                AnalysisCandidateEvidenceLink("0SEG000000001", 1, ContextEvidenceRole.SUPPORTS),
                            ),
                            createdSequence = 1,
                            lastEvidenceSequence = 1,
                            aiSemanticRevisionCount = 0,
                        ),
                    ),
                ),
            ),
        )

        assertThat(response.analysisId).isEqualTo("0K9GVJT2C4Q1Z")
        assertThat(response.status).isEqualTo("ACCEPTED")

        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo(HttpMethod.POST.name())
        assertThat(recorded.path).isEqualTo("/internal/v1/analyses")

        val body = JsonPath.parse(recorded.body.readUtf8())
        assertThat(body.read<String>("$.analysisId")).isEqualTo("0K9GVJT2C4Q1Z")
        assertThat(body.read<String>("$.noteId")).isEqualTo("0HZX2K7M9Q4AB")
        assertThat(body.read<String>("$.callbackUrl"))
            .isEqualTo("http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z")
        assertThat(body.read<String>("$.segments[0].segmentId")).isEqualTo("0SEG000000001")
        assertThat(body.read<String>("$.segments[0].text")).isEqualTo("안건 공유")
        assertThat(body.read<Int>("$.segments[0].startMs")).isZero()
        assertThat(body.read<Int>("$.segments[0].endMs")).isEqualTo(1200)
        assertThat(body.read<String>("$.candidateLedger.snapshotKey")).isEqualTo("a".repeat(64))
        assertThat(body.read<Map<String, Any>>("$.candidateLedger.candidates[0]").keys).containsExactlyInAnyOrder(
            "candidateId",
            "revision",
            "kind",
            "status",
            "closeReason",
            "content",
            "evidenceLinks",
            "createdSequence",
            "lastEvidenceSequence",
            "aiSemanticRevisionCount",
        )
        assertThat(body.read<String>("$.candidateLedger.candidates[0].candidateId"))
            .isEqualTo("0K9GVJT2C4Q2B")
        assertThat(body.read<String>("$.candidateLedger.candidates[0].evidenceLinks[0].segmentId"))
            .isEqualTo("0SEG000000001")
    }

    @Test
    fun `본문을 비우는 h2c 업그레이드를 시도하지 않는다`() {
        server.enqueue(
            MockResponse()
                .setResponseCode(202)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"analysisId":"0K9GVJT2C4Q1Z","status":"ACCEPTED"}"""),
        )

        api().createAnalysis(
            CreateAnalysisApiRequest(
                analysisId = "0K9GVJT2C4Q1Z",
                noteId = "0HZX2K7M9Q4AB",
                callbackUrl = "http://server.test/internal/v1/callbacks/analyses/0K9GVJT2C4Q1Z",
                speakerState = "NONE",
                segments = listOf(
                    SegmentPayload(segmentId = "0SEG000000001", text = "안건 공유", startMs = 0, endMs = 1200),
                ),
                candidateLedger = AnalysisCandidateLedger("a".repeat(64), emptyList()),
            ),
        )

        val recorded = server.takeRequest()
        // 이 셋이 APP-217의 회귀 감시다. HTTP/2 기본값으로 되돌리면 JDK 클라이언트가 본문 없는
        // 업그레이드 요청을 보내고, 상대가 101이 아닌 정상 응답을 주므로 재시도하지 않는다 —
        // 프로덕션에서 벌어진 일 그대로다.
        assertThat(recorded.body.size).isGreaterThan(0)
        assertThat(recorded.getHeader("Upgrade")).isNull()
        assertThat(recorded.getHeader("HTTP2-Settings")).isNull()
    }
}
