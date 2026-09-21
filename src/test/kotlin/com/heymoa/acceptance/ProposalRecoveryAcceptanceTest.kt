@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.acceptance

import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.ProposalSteps
import com.heymoa.support.acceptance.후보원장준비
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.stomp.NoteTopicSocket
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Duration

class ProposalRecoveryAcceptanceTest(private val 후보: ProposalSteps, private val objectMapper: ObjectMapper) :
    AbstractAcceptanceTest() {
    /**
     * **여기만 반복한다.** 이 검사는 구독을 닫고 다시 여는 유일한 자리이고, 닫기는 STOMP
     * `DISCONNECT` 가 서버에 닿는 시점에 달려 있어 회차마다 다른 순서로 돈다. 2·3회차는 앞
     * 회차가 남긴 구독 상태 위에서 도는 셈이라, 해지가 새면 「replay 하지 않는다」가 그때
     * 뒤집힌다. 형제 둘은 구독을 닫지 않아 반복이 새로 밟는 경로가 없어 `@Test` 로 내렸다.
     *
     * 반복이 실패를 낸 기록은 아직 없다. 한 번이라도 나면 그 회차 번호를 여기 적는다.
     */
    @RepeatedTest(3)
    fun `재연결은 과거 event를 replay하지 않고 REST 뒤 새 판을 이어 받는다`() {
        val 준비 = 후보.후보원장을_준비한다()
        val 첫토픽 = 후보.토픽을_구독한다(준비.멤버, 준비.노트ID)

        후보.후보를_적용한다(준비, "recovery-create", 0, 3, listOf(createDelta(준비, "첫 결정", 1)))
        val revision1 = proposalEvent(첫토픽)
        runEvent(첫토픽, "recovery-create")
        val proposalId = revision1.at("/proposal/proposalId").asString()
        첫토픽.close()

        후보.후보를_적용한다(
            준비,
            "recovery-amend",
            3,
            6,
            listOf(changeDelta(준비, "AMEND", proposalId, 1, "두 번째 결정", listOf("SUPPORTS" to 4))),
        )

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 새토픽 ->
            assertThat(새토픽.poll(Duration.ofMillis(300))).isNull()
            assertThat(restSnapshot(준비).at("/data/proposals/0/revision").asLong()).isEqualTo(2)

            후보.후보를_적용한다(
                준비,
                "recovery-correct",
                6,
                9,
                listOf(changeDelta(준비, "CORRECT", proposalId, 2, "세 번째 결정", listOf("SUPPORTS" to 7, "REFUTES" to 8))),
            )
            val revision3 = proposalEvent(새토픽)

            assertThat(revision3.at("/proposal/revision").asLong()).isEqualTo(3)
            assertThat(revision3.path("proposal")).isEqualTo(restSnapshot(준비).at("/data/proposals/0"))
        }
    }

    @Test
    fun `REAFFIRM은 판 event 없이 run 과 REST 인용만 보강한다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "reaffirm-create", 0, 3, listOf(createDelta(준비, "첫 결정", 1)))
            val create = proposalEvent(토픽)
            runEvent(토픽, "reaffirm-create")
            val proposalId = create.at("/proposal/proposalId").asString()

            후보.후보를_적용한다(준비, "reaffirm-existing", 3, 6, listOf(reaffirmDelta(준비, proposalId, 1, 4)))
            val run = runEvent(토픽, "reaffirm-existing")

            assertThat(토픽.poll(Duration.ofMillis(300))).isNull()
            assertThat(run.at("/range/applyStatus").asString()).isEqualTo("APPLIED")

            val head = restSnapshot(준비).at("/data/proposals/0")
            assertThat(head.path("revision").asLong()).isEqualTo(1)
            assertThat(head.path("lastEvidenceSequence").asLong()).isEqualTo(4)
            assertThat(head.path("citations").values().map { it.path("sequence").asLong() }).containsExactly(1, 4)

            val history = historySnapshot(준비, proposalId).at("/data/revisions")
            assertThat(history).hasSize(1)
            assertThat(history[0].path("lastEvidenceSequence").asLong()).isEqualTo(4)
            assertThat(history[0].path("citations").values().map { it.path("sequence").asLong() }).containsExactly(1, 4)
        }
    }

    @Test
    fun `멤버십을 잃으면 REST는 존재를 숨기고 기존 topic 구독도 끊긴다`() {
        val 준비 = 후보.후보원장을_준비한다()

        후보.토픽을_구독한다(준비.멤버, 준비.노트ID).use { 토픽 ->
            후보.후보를_적용한다(준비, "membership-create", 0, 3, listOf(createDelta(준비, "첫 결정", 1)))
            val create = proposalEvent(토픽)
            runEvent(토픽, "membership-create")
            val proposalId = create.at("/proposal/proposalId").asString()

            후보.추방한다(준비)
            val listError = 후보.후보_목록을_조회한다(준비.멤버, 준비.노트ID).statusCode(404).extract().body().asString()
            val historyError = 후보.후보_history를_조회한다(
                준비.멤버,
                준비.노트ID,
                proposalId,
            ).statusCode(404).extract().body().asString()
            listOf(listError, historyError).forEach { body ->
                assertThat(objectMapper.readTree(body).path("data").isNull).isTrue()
                assertThat(body).doesNotContain(proposalId, "citations", "runs")
            }

            후보.토픽_멤버십을_재검증한다()
            후보.후보를_적용한다(
                준비,
                "membership-amend",
                3,
                6,
                listOf(changeDelta(준비, "AMEND", proposalId, 1, "두 번째 결정", listOf("SUPPORTS" to 4))),
            )

            assertThat(토픽.poll(Duration.ofMillis(300))).isNull()
        }
    }

    private fun proposalEvent(socket: NoteTopicSocket): JsonNode =
        socket.await(predicate = { it.path("type").asString() == "proposal.changed" })

    private fun runEvent(socket: NoteTopicSocket, runId: String): JsonNode = socket.await(
        predicate = {
            it.path("type").asString() == "transcript-analysis-run.applied" &&
                it.at("/range/runId").asString() == TestTsid.of(runId)
        },
    )

    private fun restSnapshot(준비: 후보원장준비): JsonNode =
        후보.후보_목록을_조회한다(준비.멤버, 준비.노트ID).statusCode(200).extract().body().asString().let(objectMapper::readTree)

    private fun historySnapshot(준비: 후보원장준비, proposalId: String): JsonNode = 후보.후보_history를_조회한다(
        준비.멤버,
        준비.노트ID,
        proposalId,
    ).statusCode(200).extract().body().asString().let(objectMapper::readTree)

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

    private fun reaffirmDelta(준비: 후보원장준비, proposalId: String, revision: Long, sequence: Int) = mapOf(
        "operation" to "REAFFIRM",
        "targetProposalId" to proposalId,
        "expectedTargetRevision" to revision,
        "citations" to listOf(citation(준비, "SUPPORTS", sequence)),
    )

    private fun citation(준비: 후보원장준비, role: String, sequence: Int) =
        mapOf("segmentId" to 준비.세그먼트[sequence - 1].segmentId, "role" to role)
}
