@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.acceptance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.ContextCandidateSteps
import com.heymoa.support.acceptance.후보원장준비
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.stomp.NoteTopicSocket
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ContextCandidateDeliveryAcceptanceTest(
    private val 후보: ContextCandidateSteps,
    private val objectMapper: ObjectMapper,
) : AbstractAcceptanceTest() {
    @Test
    fun `적용한 명제와 run 구간은 REST 정본과 노트 토픽에서 같다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "accept-create", 0, 3, listOf(createDelta(준비, "출시일을 확정했습니다.", 1)))
            val 정본 = 후보.후보_목록을_조회한다(준비.멤버, 준비.노트ID).statusCode(200).extract().body().jsonPath()

            후보.중계한다()
            val 변경 = proposalEvent(토픽)
            val 범위 = runEvent(토픽, "accept-create")

            assertThat(변경.path("proposal"))
                .isEqualTo(objectMapper.valueToTree<JsonNode>(정본.getMap<String, Any?>("data.proposals[0]")))
            assertThat(범위.path("range"))
                .isEqualTo(objectMapper.valueToTree<JsonNode>(정본.getMap<String, Any?>("data.runs[0]")))
            assertThat(변경.path("changeOrdinal").asInt()).isZero()
            assertThat(변경.at("/proposal/revisionSource").asText()).isEqualTo("LIVE")
            assertThat(변경.at("/proposal/closeReason").isNull).isTrue()
            assertThat(변경.at("/proposal/resolvesProposalId").isNull).isTrue()
            assertThat(범위.path("occurredAt").asText()).isEqualTo(범위.at("/range/appliedAt").asText())
        }
    }

    @Test
    fun `중복되고 역순인 명제 event도 공개 식별자로 REST head에 수렴한다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "dedup-create", 0, 3, listOf(createDelta(준비, "첫 결정", 1)))
            후보.중계한다()
            val revision1 = proposalEvent(토픽)
            val run1 = runEvent(토픽, "dedup-create")
            val proposalId = revision1.at("/proposal/proposalId").asText()

            후보.후보를_적용한다(
                준비,
                "dedup-amend",
                3,
                6,
                listOf(changeDelta(준비, "AMEND", proposalId, 1, "수정한 결정", listOf("SUPPORTS" to 4))),
            )
            후보.중계한다()
            val revision2 = proposalEvent(토픽)
            val run2 = runEvent(토픽, "dedup-amend")

            val publicUnique = listOf(revision2, revision2, revision1).distinctBy {
                it.path("eventId").asText() to it.path("changeOrdinal").asInt()
            }
            val reduced = publicUnique.groupBy { it.at("/proposal/proposalId").asText() }
                .mapValues { (_, events) -> events.maxBy { it.at("/proposal/revision").asLong() } }
                .getValue(proposalId)

            assertThat(publicUnique).hasSize(2)
            assertThat(reduced.path("proposal")).isEqualTo(restSnapshot(준비).at("/data/proposals/0"))
            assertThat(reduced.at("/proposal/revision").asLong()).isEqualTo(2)
            assertThat(listOf(run2, run2, run1).distinctBy { it.path("eventId").asText() }).hasSize(2)
        }
    }

    private fun proposalEvent(socket: NoteTopicSocket): JsonNode =
        socket.await(predicate = { it.path("type").asText() == "proposal.changed" })

    private fun runEvent(socket: NoteTopicSocket, runId: String): JsonNode = socket.await(
        predicate = {
            it.path("type").asText() == "transcript-analysis-run.applied" &&
                it.at("/range/runId").asText() == TestTsid.of(runId)
        },
    )

    private fun restSnapshot(준비: 후보원장준비): JsonNode =
        후보.후보_목록을_조회한다(준비.멤버, 준비.노트ID).statusCode(200).extract().body().asString().let(objectMapper::readTree)

    private fun createDelta(준비: 후보원장준비, content: String, sequence: Int) = mapOf(
        "operation" to "CREATE",
        "resultKind" to "DECISION",
        "content" to content,
        "citations" to listOf(citation(준비, "SUPPORTS", sequence)),
    )

    private fun changeDelta(
        준비: 후보원장준비,
        operation: String,
        proposalId: String,
        revision: Long,
        content: String,
        citations: List<Pair<String, Int>>,
    ) = mapOf(
        "operation" to operation,
        "targetProposalId" to proposalId,
        "expectedTargetRevision" to revision,
        "content" to content,
        "citations" to citations.map { (role, sequence) -> citation(준비, role, sequence) },
    )

    private fun citation(준비: 후보원장준비, role: String, sequence: Int) =
        mapOf("segmentId" to 준비.세그먼트[sequence - 1].segmentId, "role" to role)
}
