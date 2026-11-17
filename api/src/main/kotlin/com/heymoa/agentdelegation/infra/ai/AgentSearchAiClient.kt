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
            // HTTP/1.1 전용이 필수입니다. 이유는 `AgentChatAiClient` 의 requestFactory 에 있습니다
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
