package com.heymoa.acceptance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.ContextCandidateSteps
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.stomp.NoteTopicSocket
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ContextCandidateDeliveryAcceptanceTest(
    private val 후보: ContextCandidateSteps,
    private val objectMapper: ObjectMapper,
) : AbstractAcceptanceTest() {
    @Test
    fun `적용한 후보와 범위는 REST 정본과 노트 토픽에서 같다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(
                준비,
                "accept-create",
                0,
                3,
                listOf(
                    mapOf(
                        "outputOrdinal" to 0,
                        "operation" to "CREATE",
                        "resultKind" to "DECISION",
                        "content" to "출시일을 확정했습니다.",
                        "evidence" to listOf(mapOf("role" to "SUPPORTS", "line" to 1)),
                        "contextAnchors" to emptyList<Int>(),
                    ),
                ),
            )
            val 정본 = 후보.후보_목록을_조회한다(준비.멤버, 준비.노트ID)
                .statusCode(200)
                .extract()
                .body()
                .jsonPath()

            후보.중계한다()
            val 변경 = 토픽.await(predicate = { it.path("type").asText() == "context.candidate.changed" })
            val 범위 = 토픽.await(predicate = { it.path("type").asText() == "context.classification.batch.applied" })

            assertThat(변경.path("candidate"))
                .isEqualTo(objectMapper.valueToTree<JsonNode>(정본.getMap<String, Any?>("data.candidates[0]")))
            assertThat(범위.path("range"))
                .isEqualTo(objectMapper.valueToTree<JsonNode>(정본.getMap<String, Any?>("data.appliedRanges[0]")))
            assertThat(변경.path("changeOrdinal").asInt()).isZero()
            assertThat(변경.at("/candidate/revisionSource").asText()).isEqualTo("LIVE")
            assertThat(변경.at("/candidate/closeReason").isNull).isTrue()
            assertThat(변경.at("/candidate/resolvesCandidateId").isNull).isTrue()
            assertThat(범위.path("occurredAt").asText()).isEqualTo(범위.at("/range/appliedAt").asText())
        }
    }

    @Test
    fun `중복되고 역순인 후보 event도 공개 식별자로 REST head에 수렴한다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "dedup-create", 0, 3, listOf(createDelta("첫 결정", 1)))
            후보.중계한다()
            val revision1 = candidateEvent(토픽)
            val batch1 = batchEvent(토픽, "dedup-create")
            val candidateId = revision1.at("/candidate/candidateId").asText()

            후보.후보를_적용한다(
                준비,
                "dedup-amend",
                3,
                6,
                listOf(changeDelta("AMEND", candidateId, 1, "수정한 결정", listOf(evidence("SUPPORTS", 4)))),
            )
            후보.중계한다()
            val revision2 = candidateEvent(토픽)
            val batch2 = batchEvent(토픽, "dedup-amend")

            val publicUnique = listOf(revision2, revision2, revision1).distinctBy {
                it.path("eventId").asText() to it.path("changeOrdinal").asInt()
            }
            val reduced = publicUnique.groupBy { it.at("/candidate/candidateId").asText() }
                .mapValues { (_, events) -> events.maxBy { it.at("/candidate/revision").asLong() } }
                .getValue(candidateId)
            val rest = restSnapshot(준비.멤버, 준비.노트ID)

            assertThat(publicUnique).hasSize(2)
            assertThat(reduced.path("candidate"))
                .isEqualTo(rest.at("/data/candidates/0"))
            assertThat(reduced.at("/candidate/revision").asLong()).isEqualTo(2)
            assertThat(listOf(batch2, batch2, batch1).distinctBy { it.path("eventId").asText() }).hasSize(2)
        }
    }

    private fun candidateEvent(socket: NoteTopicSocket): JsonNode = socket.await(
        predicate = { it.path("type").asText() == "context.candidate.changed" },
    )

    private fun batchEvent(socket: NoteTopicSocket, runKey: String): JsonNode = socket.await(
        predicate = {
            it.path("type").asText() == "context.classification.batch.applied" &&
                it.at("/range/runKey").asText() == TestTsid.of(runKey)
        },
    )

    private fun restSnapshot(user: com.heymoa.user.domain.User, noteId: String): JsonNode = 후보.후보_목록을_조회한다(user, noteId)
        .statusCode(200)
        .extract()
        .body()
        .asString()
        .let(objectMapper::readTree)

    private fun createDelta(content: String, line: Int) = mapOf(
        "outputOrdinal" to 0,
        "operation" to "CREATE",
        "resultKind" to "DECISION",
        "content" to content,
        "evidence" to listOf(evidence("SUPPORTS", line)),
        "contextAnchors" to emptyList<Int>(),
    )

    private fun changeDelta(
        operation: String,
        candidateId: String,
        revision: Long,
        content: String,
        evidence: List<Map<String, Any>>,
    ) = mapOf(
        "outputOrdinal" to 0,
        "operation" to operation,
        "targetCandidateId" to candidateId,
        "expectedTargetRevision" to revision,
        "content" to content,
        "evidence" to evidence,
        "contextAnchors" to emptyList<Int>(),
    )

    private fun evidence(role: String, line: Int) = mapOf("role" to role, "line" to line)
}
