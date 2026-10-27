package com.heymoa.agentdelegation.infra.ai

import com.heymoa.agentdelegation.application.AgentSearchPort
import com.heymoa.agentdelegation.application.dto.AgendaSearchHit
import com.heymoa.agentdelegation.application.dto.AgentSearchHits
import com.heymoa.agentdelegation.application.dto.KnowledgeSearchHit
import com.heymoa.agentdelegation.application.dto.MeetingRecordSearchHit
import com.heymoa.agentdelegation.application.dto.ProposalSearchHit
import com.heymoa.agentdelegation.application.dto.TranscriptSearchHit
import com.heymoa.shared.infra.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.util.concurrent.TimeUnit

/**
 * heymoa-ai 의 대상별 검색 경로 다섯을 부른다(APP-1463) — `POST /internal/v1/{대상}/search`. 호출 방식(빌더·HTTP/1.1·base-url)은
 * 턴 시작(`AgentChatAiClient`)과 같다.
 *
 * **검색 경로에만 `X-Internal-Token` 을 싣는다.** ai 의 검색 경로는 처음부터 토큰을 요구한다. 채팅·제목 경로에 싣는 것은 ai 가
 * 그 경로의 검사를 켜는 시점과 함께 정한다(docs `contracts/server-ai.md` §4).
 *
 * 차단기를 안 건다. 실패는 대상 하나의 [AgentSearchHits.Unavailable] 로 끝나고, 채팅 차단기와 합치면 검색 실패가 채팅을 끊는다.
 * 실패 로그는 「누가 고쳐야 하나」로 레벨을 가른다 — 401·400 은 server 의 설정·요청이 틀린 것이라 ERROR, 424·5xx·시간 초과는
 * ai 쪽 일시 장애라 WARN 이다. 질의문은 남기지 않는다(사용자가 쓴 글).
 */
@Component
class AgentSearchAiClient(
    restClientBuilder: RestClient.Builder,
    analysis: AnalysisProperties,
    properties: AgentSearchProperties,
    @Value("\${internal-api.token}") private val internalToken: String,
) : AgentSearchPort {
    private val log = LoggerFactory.getLogger(javaClass)

    private val restClient = restClientBuilder
        .baseUrl(analysis.ai.baseUrl.toString())
        .requestFactory(
            // HTTP/1.1 전용이 필수다 — 이유는 `AgentChatAiClient` 의 requestFactory
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(properties.connectTimeout)
                setReadTimeout(properties.readTimeout)
            },
        )
        .build()

    override fun transcripts(query: String, noteIds: Collection<String>, limit: Int) = search(
        "transcripts",
        NoteScopedRequest(query, noteIds, limit),
        TranscriptResponse::class.java,
    ) {
        it.items.sortedBy(TranscriptItem::rank).map { item ->
            TranscriptSearchHit(item.noteId, item.startMs, item.text)
        }
    }

    override fun proposals(query: String, noteIds: Collection<String>, limit: Int) = search(
        "proposals",
        NoteScopedRequest(query, noteIds, limit),
        ProposalResponse::class.java,
    ) {
        it.items.sortedBy(ProposalItem::rank).map { item ->
            ProposalSearchHit(item.noteId, item.proposalId, item.revision)
        }
    }

    override fun agendas(query: String, noteIds: Collection<String>, limit: Int) = search(
        "agendas",
        NoteScopedRequest(query, noteIds, limit),
        AgendaResponse::class.java,
    ) { it.items.sortedBy(AgendaItem::rank).map { item -> AgendaSearchHit(item.noteId, item.agendaId) } }

    override fun knowledge(query: String, projectIds: Collection<String>, limit: Int) = search(
        "knowledge",
        KnowledgeRequest(query, projectIds, limit),
        KnowledgeResponse::class.java,
    ) {
        it.items.sortedBy(KnowledgeItem::rank).map { item ->
            KnowledgeSearchHit(item.projectId, item.itemId, item.revision)
        }
    }

    override fun meetingRecords(query: String, noteIds: Collection<String>, limit: Int) = search(
        "meeting-records",
        NoteScopedRequest(query, noteIds, limit),
        MeetingRecordResponse::class.java,
    ) {
        it.items.sortedBy(MeetingRecordItem::rank).map { item ->
            MeetingRecordSearchHit(item.noteId, item.itemId, item.revision)
        }
    }

    private fun <R : Any, T> search(
        target: String,
        request: Any,
        responseType: Class<R>,
        hits: (R) -> List<T>,
    ): AgentSearchHits<T> {
        val startedAt = System.nanoTime()
        return try {
            restClient.post()
                .uri("/internal/v1/{target}/search", target)
                .contentType(MediaType.APPLICATION_JSON)
                .header(INTERNAL_TOKEN_HEADER, internalToken)
                .body(request)
                .exchange { _, response ->
                    val status = response.statusCode.value()
                    when {
                        response.statusCode.is2xxSuccessful -> {
                            val found = response.bodyTo(responseType)?.let(hits).orEmpty()
                            log.info(
                                "에이전트 검색 완료: target={}, count={}, elapsedMs={}",
                                target,
                                found.size,
                                elapsedMs(startedAt),
                            )
                            AgentSearchHits.Found(found)
                        }

                        status == HttpStatus.UNAUTHORIZED.value() || status == HttpStatus.BAD_REQUEST.value() -> {
                            log.error("에이전트 검색 거절: target={}, statusCode={}", target, status)
                            AgentSearchHits.Unavailable
                        }

                        else -> {
                            log.warn("에이전트 검색 실패: target={}, statusCode={}", target, status)
                            AgentSearchHits.Unavailable
                        }
                    }
                }
        } catch (exception: RestClientException) {
            // 연결 실패·시간 초과·본문을 못 읽음. 경계 로그(`OutboundHttpLoggingInterceptor`)가 소요 ms 를 이미 남겼다
            log.warn("에이전트 검색 실패: target={}, exception={}", target, exception.javaClass.simpleName)
            AgentSearchHits.Unavailable
        }
    }

    private fun elapsedMs(startedAt: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    private data class NoteScopedRequest(val query: String, val noteIds: Collection<String>, val limit: Int)

    private data class KnowledgeRequest(val query: String, val projectIds: Collection<String>, val limit: Int)

    private data class TranscriptResponse(val items: List<TranscriptItem> = emptyList())

    private data class TranscriptItem(val rank: Int, val noteId: String, val startMs: Long, val text: String)

    private data class ProposalResponse(val items: List<ProposalItem> = emptyList())

    private data class ProposalItem(val rank: Int, val noteId: String, val proposalId: String, val revision: Long)

    private data class AgendaResponse(val items: List<AgendaItem> = emptyList())

    private data class AgendaItem(val rank: Int, val noteId: String, val agendaId: String)

    private data class KnowledgeResponse(val items: List<KnowledgeItem> = emptyList())

    private data class KnowledgeItem(val rank: Int, val projectId: String, val itemId: String, val revision: Long)

    private data class MeetingRecordResponse(val items: List<MeetingRecordItem> = emptyList())

    private data class MeetingRecordItem(val rank: Int, val noteId: String, val itemId: String, val revision: Long)

    private companion object {
        const val INTERNAL_TOKEN_HEADER = "X-Internal-Token"
    }
}
