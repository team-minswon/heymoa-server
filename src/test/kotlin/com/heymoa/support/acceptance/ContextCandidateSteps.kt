package com.heymoa.support.acceptance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.contextclassification.application.TranscriptAnalysisRunRepository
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
    private val objectMapper: ObjectMapper,
    private val runRepository: TranscriptAnalysisRunRepository,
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
        runId: String,
        afterSequence: Long,
        toSequence: Long,
        deltas: List<Map<String, Any?>>,
    ): JsonNode {
        val body = mapOf(
            "fromSequence" to afterSequence + 1,
            "toSequence" to toSequence,
            "deltas" to deltas,
            "drops" to emptyList<Any>(),
        )
        val result = given()
            .header(INTERNAL_TOKEN_HEADER, internalToken)
            .body(objectMapper.writeValueAsString(body))
            .put("/internal/v1/notes/${준비.노트ID}/transcript-analysis-runs/${TestTsid.of(runId)}")
            .then()
            .statusCode(200)
            .extract()
            .body()
            .asString()
            .let(objectMapper::readTree)
        발행을_기다린다(TestTsid.of(runId))
        return result
    }

    /**
     * 커밋 직후 kick 이 다른 스레드에서 발행하므로 돌아올 때 이미 나간 상태로 맞춘다. "구독 전에
     * 나간 것은 replay 되지 않는다" 같은 흐름이 이 순서를 전제한다.
     */
    private fun 발행을_기다린다(runId: String) {
        val deadline = System.nanoTime() + PUBLISH_TIMEOUT.toNanos()
        while (System.nanoTime() < deadline) {
            if (runRepository.findById(runId)?.publishedAt != null) return
            Thread.sleep(PUBLISH_POLL_MILLIS)
        }
        error("run 이 발행되지 않았습니다: runId=$runId")
    }

    fun 후보_목록을_조회한다(사용자: User, 노트ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/proposals")
        .then()

    fun 후보_history를_조회한다(사용자: User, 노트ID: String, 후보ID: String): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/notes/$노트ID/proposals/$후보ID/revisions")
        .then()

    fun 토픽_멤버십을_재검증한다() = subscriptions.revalidateSubscriptions()

    fun 추방한다(준비: 후보원장준비) = workspaceSteps.추방한다(준비.관리자, 준비.워크스페이스, 준비.멤버)

    private companion object {
        /** kick 이 다른 스레드에서 발행을 끝내기까지 기다리는 상한. 브로커 대기(RecordingBrokerChannel)와 같은 값이다. */
        val PUBLISH_TIMEOUT: Duration = Duration.ofSeconds(5)
        const val PUBLISH_POLL_MILLIS = 20L
    }
}

data class 후보원장준비(val 관리자: User, val 멤버: User, val 워크스페이스: Workspace, val 노트ID: String, val 세그먼트: List<전사구간>)

data class 전사구간(val segmentId: String, val sequence: Long, val text: String)
