package com.heymoa.support.acceptance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.contextclassification.application.RelayContextOutboxService
import com.heymoa.contextclassification.presentation.api.dto.ApplyRunPayloadCodec
import com.heymoa.note.presentation.ws.NoteTopicSubscriptionInterceptor
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.stomp.NoteTopicSocket
import com.heymoa.support.stomp.TranscriptionSocketClient
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Component
class ContextCandidateSteps(
    private val fixtures: Fixtures,
    private val auth: AcceptanceAuth,
    private val socketClient: TranscriptionSocketClient,
    private val messagingTemplate: SimpMessagingTemplate,
    private val sessionRepository: TranscriptionSessionJpaRepository,
    private val segmentRepository: TranscriptSegmentJpaRepository,
    private val payloadCodec: ApplyRunPayloadCodec,
    private val objectMapper: ObjectMapper,
    private val relay: RelayContextOutboxService,
    private val subscriptions: NoteTopicSubscriptionInterceptor,
    private val workspaceSteps: WorkspaceSteps,
    @param:Value("\${internal-api.token}") private val internalToken: String,
) {
    fun 후보원장을_준비한다(): 후보원장준비 {
        val fixture = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val member = fixtures.addMember(fixture.workspace)
        val session = sessionRepository.saveAndFlush(
            TranscriptionSession.create(fixture.noteId, Instant.now().plusSeconds(60)).also {
                it.activate(Instant.now(), 0, 16_000, 1)
            },
        )
        val texts = (1..15).map { sequence -> "${sequence}번째 연속 전사입니다" }
        val segments = texts.mapIndexed { index, text ->
            val sequence = index + 1L
            segmentRepository.saveAndFlush(
                TranscriptSegment.create(
                    requireNotNull(session.id),
                    fixture.noteId,
                    sequence,
                    text,
                    index * 1_000L,
                    (index + 1) * 1_000L,
                ),
            ).let { 전사구간(requireNotNull(it.id), sequence, text) }
        }
        return 후보원장준비(fixture.user, member, fixture.workspace, fixture.noteId, segments)
    }

    fun 토픽을_구독한다(사용자: User, 노트ID: String): NoteTopicSocket {
        val socket = socketClient.subscribeNoteTopic(노트ID, auth.인증쿠키(사용자))
        val deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos()
        while (System.nanoTime() < deadline) {
            val nonce = UUID.randomUUID().toString()
            messagingTemplate.convertAndSend(
                "/topic/notes/$노트ID",
                mapOf("type" to "test.note-topic.ready", "nonce" to nonce),
            )
            val received = socket.pollControl(
                predicate = { it.path("nonce").asText() == nonce },
                timeout = Duration.ofMillis(50),
            )
            if (received != null) return socket
        }
        socket.close()
        error("Note topic 구독이 broker message를 받지 못했습니다.")
    }

    fun 후보를_적용한다(
        준비: 후보원장준비,
        runKey: String,
        afterSequence: Long,
        toSequence: Long,
        deltas: List<Map<String, Any?>>,
    ): JsonNode {
        val contextFromSequence = if (afterSequence == 0L) null else maxOf(1L, afterSequence + 1L - 40L)
        val snapshotRequest = given()
            .header(INTERNAL_TOKEN_HEADER, internalToken)
            .queryParam("afterSequence", afterSequence)
            .queryParam("toSequence", toSequence)
        contextFromSequence?.let { snapshotRequest.queryParam("contextFromSequence", it) }
        val snapshot = snapshotRequest
            .get("/internal/v1/notes/${준비.노트ID}/classification-snapshot")
            .then()
            .statusCode(200)
            .extract()
            .body()
            .asString()
            .let(objectMapper::readTree)
        val batch = snapshot.at("/data/batch")
        val body = linkedMapOf<String, Any?>(
            "schemaVersion" to 1,
            "snapshotKey" to snapshot.at("/data/snapshotKey").asText(),
            "payloadHash" to "0".repeat(64),
            "fromSequence" to batch.path("fromSequence").asLong(),
            "toSequence" to batch.path("toSequence").asLong(),
            "contextFromSequence" to contextFromSequence,
            "modelVersion" to "acceptance-model",
            "promptVersion" to "acceptance-prompt",
            "tokenizerVersion" to "tiktoken:0.13.0:o200k_base",
            "shortlistVersion" to "v1",
            "renderedLineMap" to renderedLines(
                snapshot.at("/data/beforeSequence"),
                batch.path("segments"),
            ),
            "shortlist" to snapshot.at("/data/candidates").map {
                mapOf(
                    "ordinal" to it.path("ordinal").asInt(),
                    "candidateId" to it.path("candidateId").asText(),
                    "channel" to "RECENT",
                )
            },
            "rawDeltaCount" to deltas.size,
            "semanticUnitCount" to deltas.size,
            "deltas" to deltas,
            "drops" to emptyList<Any>(),
            "partialInvalid" to false,
            "rawDeltaSaturated" to false,
            "semanticUnitSaturated" to false,
            "runStartedAt" to "2026-08-25T01:02:03.000Z",
            "runCompletedAt" to "2026-08-25T01:02:04.000Z",
        ).let { objectMapper.valueToTree<ObjectNode>(it) }
        body.put("payloadHash", payloadCodec.canonicalize(objectMapper.writeValueAsString(body)).sha256)

        return given()
            .header(INTERNAL_TOKEN_HEADER, internalToken)
            .body(objectMapper.writeValueAsString(body))
            .put("/internal/v1/notes/${준비.노트ID}/classification-runs/${TestTsid.of(runKey)}")
            .then()
            .statusCode(200)
            .extract()
            .body()
            .asString()
            .let(objectMapper::readTree)
    }

    fun 후보_목록을_조회한다(사용자: User, 노트ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/context-candidates")
        .then()

    fun 후보_history를_조회한다(사용자: User, 노트ID: String, 후보ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/context-candidates/$후보ID/revisions")
        .then()

    fun 중계한다(limit: Int = 100) = relay(limit)

    fun 토픽_멤버십을_재검증한다() = subscriptions.revalidateSubscriptions()

    fun 추방한다(준비: 후보원장준비) = workspaceSteps.추방한다(준비.관리자, 준비.워크스페이스, 준비.멤버)

    private fun renderedLines(window: JsonNode, batch: JsonNode): List<Map<String, Any>> =
        (window.map { "WINDOW" to it } + batch.map { "BATCH" to it }).mapIndexed { index, (source, segment) ->
            val text = segment.path("text").asText()
            mapOf(
                "line" to index + 1,
                "source" to source,
                "segmentId" to segment.path("segmentId").asText(),
                "sequence" to segment.path("sequence").asLong(),
                "startOffset" to 0,
                "endOffset" to text.codePointCount(0, text.length),
                "renderedTextHash" to sha256(text),
            )
        }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

data class 후보원장준비(val 관리자: User, val 멤버: User, val 워크스페이스: Workspace, val 노트ID: String, val 세그먼트: List<전사구간>)

data class 전사구간(val segmentId: String, val sequence: Long, val text: String)
