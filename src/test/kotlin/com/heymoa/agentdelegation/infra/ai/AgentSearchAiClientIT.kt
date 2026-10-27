package com.heymoa.agentdelegation.infra.ai

import ch.qos.logback.classic.Level
import com.heymoa.agentdelegation.application.dto.AgendaSearchHit
import com.heymoa.agentdelegation.application.dto.AgentSearchHits
import com.heymoa.agentdelegation.application.dto.KnowledgeSearchHit
import com.heymoa.agentdelegation.application.dto.MeetingRecordSearchHit
import com.heymoa.agentdelegation.application.dto.ProposalSearchHit
import com.heymoa.agentdelegation.application.dto.TranscriptSearchHit
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.log.LogCapture
import com.heymoa.support.mockserver.MockServers
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

class AgentSearchAiClientIT(private val client: AgentSearchAiClient) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai

    private fun json(status: Int, body: String) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    /** 응답만 enqueue 하고 넘어가면 본문이 통째로 비어도 초록이다. 도착한 요청을 연다. */
    @Test
    fun `노트 범위 검색은 경로·본문·토큰을 싣고 순위순으로 돌려준다`() {
        server.enqueue(
            json(
                200,
                """{"items":[{"rank":2,"noteId":"N2","startMs":30,"text":"둘"},{"rank":1,"noteId":"N1","startMs":10,"text":"하나"}]}""",
            ),
        )

        val hits = client.transcripts("재시도 정책", listOf("N1", "N2"), 7)

        assertThat(hits).isEqualTo(
            AgentSearchHits.Found(listOf(TranscriptSearchHit("N1", 10, "하나"), TranscriptSearchHit("N2", 30, "둘"))),
        )
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/internal/v1/transcripts/search")
        assertThat(recorded.getHeader("X-Internal-Token")).isEqualTo("test-internal-token")
        // h2c 업그레이드를 시도하면 이 헤더가 붙고 본문이 빠진다 (APP-217).
        assertThat(recorded.getHeader("Upgrade")).isNull()
        assertThat(recorded.body.readUtf8()).isEqualTo("""{"query":"재시도 정책","noteIds":["N1","N2"],"limit":7}""")
    }

    @Test
    fun `대상마다 제 경로를 부르고 지식은 프로젝트 범위를 싣는다`() {
        server.enqueue(json(200, """{"items":[{"rank":1,"noteId":"N1","proposalId":"P1","revision":3}]}"""))
        server.enqueue(json(200, """{"items":[{"rank":1,"noteId":"N1","agendaId":"A1"}]}"""))
        server.enqueue(json(200, """{"items":[{"rank":1,"projectId":"PR1","itemId":"I1","revision":2}]}"""))
        server.enqueue(json(200, """{"items":[{"rank":1,"noteId":"N1","itemId":"R1","revision":1}]}"""))

        assertThat(client.proposals("q", listOf("N1"), 10))
            .isEqualTo(AgentSearchHits.Found(listOf(ProposalSearchHit("N1", "P1", 3))))
        assertThat(client.agendas("q", listOf("N1"), 10))
            .isEqualTo(AgentSearchHits.Found(listOf(AgendaSearchHit("N1", "A1"))))
        assertThat(client.knowledge("q", listOf("PR1"), 10))
            .isEqualTo(AgentSearchHits.Found(listOf(KnowledgeSearchHit("PR1", "I1", 2))))
        assertThat(client.meetingRecords("q", listOf("N1"), 10))
            .isEqualTo(AgentSearchHits.Found(listOf(MeetingRecordSearchHit("N1", "R1", 1))))

        val requests = List(4) { server.takeRequest() }
        assertThat(requests.map { it.path }).containsExactly(
            "/internal/v1/proposals/search",
            "/internal/v1/agendas/search",
            "/internal/v1/knowledge/search",
            "/internal/v1/meeting-records/search",
        )
        assertThat(requests[2].body.readUtf8()).isEqualTo("""{"query":"q","projectIds":["PR1"],"limit":10}""")
        assertThat(requests).allSatisfy {
            assertThat(it.getHeader("X-Internal-Token")).isEqualTo("test-internal-token")
        }
    }

    @Test
    fun `424 와 5xx 는 그 대상만 쓸 수 없다로 끝내고 WARN 을 남긴다`() {
        server.enqueue(json(424, """{"code":"SEARCH_UNAVAILABLE"}"""))
        server.enqueue(json(503, "{}"))

        LogCapture(AgentSearchAiClient::class).use { logs ->
            assertThat(client.proposals("q", listOf("N1"), 10)).isEqualTo(AgentSearchHits.Unavailable)
            assertThat(client.agendas("q", listOf("N1"), 10)).isEqualTo(AgentSearchHits.Unavailable)

            assertThat(logs.lines("에이전트 검색 실패", Level.WARN)).containsExactly(
                "에이전트 검색 실패: target=proposals, statusCode=424",
                "에이전트 검색 실패: target=agendas, statusCode=503",
            )
        }
    }

    /** 토큰이 틀렸거나 server 가 계약을 어긴 요청을 보냈다. 사람이 고쳐야 하니 ERROR 다. */
    @Test
    fun `401 과 400 은 쓸 수 없다로 끝내고 ERROR 를 남긴다`() {
        server.enqueue(json(401, "{}"))
        server.enqueue(json(400, "{}"))

        LogCapture(AgentSearchAiClient::class).use { logs ->
            assertThat(client.knowledge("q", listOf("PR1"), 10)).isEqualTo(AgentSearchHits.Unavailable)
            assertThat(client.meetingRecords("q", listOf("N1"), 10)).isEqualTo(AgentSearchHits.Unavailable)

            assertThat(logs.lines("에이전트 검색 거절", Level.ERROR)).containsExactly(
                "에이전트 검색 거절: target=knowledge, statusCode=401",
                "에이전트 검색 거절: target=meeting-records, statusCode=400",
            )
        }
    }

    @Test
    fun `연결이 끊기거나 읽기 시간을 넘기면 쓸 수 없다로 끝낸다`() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        // 시험 설정의 읽기 시간(1초)보다 늦게 상태 줄을 보낸다
        server.enqueue(json(200, """{"items":[]}""").setHeadersDelay(3, TimeUnit.SECONDS))

        assertThat(client.transcripts("q", listOf("N1"), 10)).isEqualTo(AgentSearchHits.Unavailable)
        assertThat(client.transcripts("q", listOf("N1"), 10)).isEqualTo(AgentSearchHits.Unavailable)
    }
}
