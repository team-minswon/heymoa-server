package com.heymoa.acceptance

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.ContextCandidateSteps
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.stomp.NoteTopicSocket
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.RepeatedTest
import java.time.Duration

class ContextCandidateRecoveryAcceptanceTest(
    private val 후보: ContextCandidateSteps,
    private val objectMapper: ObjectMapper,
) : AbstractAcceptanceTest() {
    @RepeatedTest(3)
    fun `재연결은 과거 event를 replay하지 않고 REST 뒤 새 revision을 이어 받는다`() {
        val 준비 = 후보.후보원장을_준비한다()
        val 첫토픽 = 후보.토픽을_구독한다(준비.멤버, 준비.노트ID)

        후보.후보를_적용한다(준비, "recovery-create", 0, 3, listOf(createDelta("첫 결정", 1)))
        후보.중계한다()
        val revision1 = candidateEvent(첫토픽)
        batchEvent(첫토픽, "recovery-create")
        val candidateId = revision1.at("/candidate/candidateId").asText()
        첫토픽.close()

        후보.후보를_적용한다(
            준비,
            "recovery-amend",
            3,
            6,
            listOf(changeDelta("AMEND", candidateId, 1, "두 번째 결정", listOf(evidence("SUPPORTS", 4)))),
        )
        후보.중계한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 새토픽 ->
            assertThat(새토픽.poll(Duration.ofMillis(300))).isNull()
            assertThat(restSnapshot(준비.멤버, 준비.노트ID).at("/data/candidates/0/revision").asLong())
                .isEqualTo(2)

            후보.후보를_적용한다(
                준비,
                "recovery-correct",
                6,
                9,
                listOf(
                    changeDelta(
                        "CORRECT",
                        candidateId,
                        2,
                        "세 번째 결정",
                        listOf(evidence("SUPPORTS", 7), evidence("REFUTES", 8)),
                    ),
                ),
            )
            후보.중계한다()
            val revision3 = candidateEvent(새토픽)

            assertThat(revision3.at("/candidate/revision").asLong()).isEqualTo(3)
            assertThat(revision3.path("candidate"))
                .isEqualTo(restSnapshot(준비.멤버, 준비.노트ID).at("/data/candidates/0"))
        }
    }

    @RepeatedTest(3)
    fun `REAFFIRM은 revision event 없이 batch와 REST evidence만 보강한다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "reaffirm-create", 0, 3, listOf(createDelta("첫 결정", 1)))
            후보.중계한다()
            val create = candidateEvent(토픽)
            batchEvent(토픽, "reaffirm-create")
            val candidateId = create.at("/candidate/candidateId").asText()

            후보.후보를_적용한다(
                준비,
                "reaffirm-existing",
                3,
                6,
                listOf(reaffirmDelta(candidateId, 1, 4)),
            )
            후보.중계한다()
            val batch = batchEvent(토픽, "reaffirm-existing")

            assertThat(토픽.poll(Duration.ofMillis(300))).isNull()
            assertThat(batch.at("/range/applyStatus").asText()).isEqualTo("APPLIED")

            val head = restSnapshot(준비.멤버, 준비.노트ID).at("/data/candidates/0")
            assertThat(head.path("revision").asLong()).isEqualTo(1)
            assertThat(head.path("revisionSource").asText()).isEqualTo("LIVE")
            assertThat(head.path("lastEvidenceSequence").asLong()).isEqualTo(4)
            assertThat(head.path("evidence").map { it.path("sequence").asLong() }).containsExactly(1, 4)

            val history = historySnapshot(준비.멤버, 준비.노트ID, candidateId).at("/data/revisions")
            assertThat(history).hasSize(1)
            assertThat(history[0].path("lastEvidenceSequence").asLong()).isEqualTo(1)
            assertThat(history[0].path("evidence").map { it.path("sequence").asLong() }).containsExactly(1, 4)
        }
    }

    @RepeatedTest(3)
    fun `멤버십을 잃으면 REST는 존재를 숨기고 기존 topic 구독도 끊긴다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "membership-create", 0, 3, listOf(createDelta("첫 결정", 1)))
            후보.중계한다()
            val create = candidateEvent(토픽)
            batchEvent(토픽, "membership-create")
            val candidateId = create.at("/candidate/candidateId").asText()

            후보.추방한다(준비)
            val listError = 후보.후보_목록을_조회한다(준비.멤버, 준비.노트ID)
                .statusCode(404).extract().body().asString()
            val historyError = 후보.후보_history를_조회한다(준비.멤버, 준비.노트ID, candidateId)
                .statusCode(404).extract().body().asString()
            listOf(listError, historyError).forEach { body ->
                assertThat(objectMapper.readTree(body).path("data").isNull).isTrue()
                assertThat(body).doesNotContain(candidateId, "evidence", "appliedRanges")
            }

            후보.토픽_멤버십을_재검증한다()
            후보.후보를_적용한다(
                준비,
                "membership-amend",
                3,
                6,
                listOf(changeDelta("AMEND", candidateId, 1, "두 번째 결정", listOf(evidence("SUPPORTS", 4)))),
            )
            후보.중계한다()

            assertThat(토픽.poll(Duration.ofMillis(300))).isNull()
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

    private fun restSnapshot(user: com.heymoa.user.domain.User, noteId: String): JsonNode =
        후보.후보_목록을_조회한다(user, noteId).statusCode(200).extract().body().asString()
            .let(objectMapper::readTree)

    private fun historySnapshot(user: com.heymoa.user.domain.User, noteId: String, candidateId: String): JsonNode =
        후보.후보_history를_조회한다(user, noteId, candidateId).statusCode(200).extract().body().asString()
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

    private fun reaffirmDelta(candidateId: String, revision: Long, line: Int) = mapOf(
        "outputOrdinal" to 0,
        "operation" to "REAFFIRM",
        "targetCandidateId" to candidateId,
        "expectedTargetRevision" to revision,
        "evidence" to listOf(evidence("SUPPORTS", line)),
        "contextAnchors" to emptyList<Int>(),
    )

    private fun evidence(role: String, line: Int) = mapOf("role" to role, "line" to line)
}
