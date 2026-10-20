package com.heymoa.acceptance

import com.heymoa.project.application.ProjectKnowledgeRepository
import com.heymoa.support.SharedAlternateContext
import com.heymoa.support.acceptance.AbstractAcceptanceTest
import com.heymoa.support.acceptance.AnalysisSteps
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import java.time.LocalDate

/**
 * 두 단계 플래그를 켠 회의 뒤 분석 흐름입니다. 요약이 먼저 나오고, 회의 안 관계는 원장에서, 담당은 화자 분리 뒤의 두 번째
 * 요청에서 옵니다.
 *
 * 플래그는 기동 때 묶이는 설정이라 [SharedAlternateContext] 묶음으로 켭니다. 같은 묶음을 쓰는 검사와 컨텍스트를 나누므로
 * 한 벌이 더 뜨지 않습니다. 옛 흐름은 플래그가 꺼진 기본 컨텍스트에서 다른 검사가 봅니다.
 */
@TestPropertySource(properties = [SharedAlternateContext.NO_PUBLISH_KICK])
class MeetingAnalysisAcceptanceTest(private val 분석: AnalysisSteps, private val knowledge: ProjectKnowledgeRepository) :
    AbstractAcceptanceTest() {
    @Test
    fun `요약을 먼저 받고 화자 분리 뒤 담당을 받아 원장 관계와 함께 확정한다`() {
        val (회의, 명제) = 분석.명제를_남기고_끝난_회의를_만든다()
        val (할일, 결정) = 명제
        분석.관계를_덧붙인다(회의.noteId, 결정, 할일)
        분석.시작한_사람을_참여자로_둔다(회의)

        val 요청A = 분석.분석을_요청한다(회의)
        분석.요청_본문을_받는다(요청A)
            .body("schemaVersion", equalTo(2))
            .body("requestedRegions", contains("SUMMARY"))
            .body("inputs.speakers", empty<Any>())

        분석.콜백을_보낸다(요청A, 판2(RUNNING, 요약(할일.proposalId, 결정.proposalId))).statusCode(204)
        분석.요약을_조회한다(회의)
            .body("data.status", equalTo("SUCCEEDED"))
            .body("data.headline.text", equalTo("금요일 배포를 정했다"))
            .body("data.topics[0].relations.kind", contains("SUPPORTS"))
        분석.흐름을_조회한다(회의).body("data.status", equalTo("ANALYZING"))

        분석.콜백을_보낸다(요청A, 판2(TERMINAL, 요약(할일.proposalId, 결정.proposalId))).statusCode(204)
        분석.흐름을_조회한다(회의).body("data.status", equalTo("REVIEWABLE"))

        분석.화자_분리를_마친_잡을_만든다(회의.noteId)
        val 요청B = 분석.분석을_요청한다(회의)
        분석.요청_본문을_받는다(요청B).body("requestedRegions", contains("RELATIONS", "ITEM_ENRICHMENT"))
        분석.콜백을_보낸다(요청B, 판2(TERMINAL, 관계(), 담당(할일.proposalId, 회의.userId), runId = TSID.Factory.getTsid().toString()))
            .statusCode(204)

        val 항목 = "data.items.find { it.originalProposalRef.proposalId == '${할일.proposalId}' }"
        val 검토본 = 분석.검토본을_조회한다(회의)
            .body("$항목.suggestedAssignment.due", equalTo("2026-10-09"))
            .body("$항목.assignee.id", equalTo(회의.userId))
            .body("$항목.due", equalTo("2026-10-09"))
            .extract()
        분석.회의_관계를_조회한다(회의).body("data.relations.label", contains("뒷받침"))
        var 선택한검토본 = 검토본
        for (원본명제 in listOf(할일, 결정)) {
            val 선택항목 = "data.items.find { it.originalProposalRef.proposalId == '${원본명제.proposalId}' }"
            선택한검토본 = 분석.항목을_프로젝트에_추가한다(
                회의,
                선택한검토본.path("$선택항목.itemId"),
                선택한검토본.path<Number>("data.reviewVersion").toLong(),
                선택한검토본.path<Number>("$선택항목.revision").toLong(),
            ).extract()
        }
        val 확정 = 분석.확정한다(회의, 선택한검토본.path("data.reviewId"), 선택한검토본.path<Number>("data.reviewVersion").toLong())
            .statusCode(200)
            .extract()
        val 검토항목ID = 검토본.path<String>("$항목.itemId")
        val 할일ID = 확정.path<String>("data.items.find { it.review.itemId == '$검토항목ID' }.approved.itemId")
        val 만든_할일 = requireNotNull(knowledge.findTask(회의.projectId, 할일ID))
        assertThat(만든_할일.assignee?.id).isEqualTo(회의.userId)
        assertThat(만든_할일.due).isEqualTo(LocalDate.parse("2026-10-09"))

        val 변경분 = 분석.지식_변경분을_조회한다(회의, 0).extract()
        val 결정항목 = 변경분.path<List<Map<String, Any>>>("data.items").single { it["kind"] == "DECISION" }
        val 항목ID = (결정항목["reference"] as Map<*, *>)["itemId"] as String
        분석.지식_항목을_조회한다(회의, 항목ID)
            .body("data.relations.items.kind", containsInAnyOrder("SUPPORTS"))
            .body("data.relations.items[0].reason", nullValue())
            .body("data.relations.items[0].evidence", empty<Any>())
        assertThat(변경분.path<Int>("data.approvalVersion")).isEqualTo(1)
    }

    @Test
    fun `사람이 담당과 기한을 고친 항목은 요청 B 결과가 늦게 와도 바뀌지 않는다`() {
        val (회의, 명제) = 분석.명제를_남기고_끝난_회의를_만든다()
        val (할일, 결정) = 명제
        분석.시작한_사람을_참여자로_둔다(회의)
        val 요청A = 분석.분석을_요청한다(회의)
        분석.콜백을_보낸다(요청A, 판2(TERMINAL, 요약(할일.proposalId, 결정.proposalId))).statusCode(204)

        val 항목 = "data.items.find { it.originalProposalRef.proposalId == '${할일.proposalId}' }"
        val 처음 = 분석.검토본을_조회한다(회의).extract()
        분석.항목의_담당과_기한을_고친다(
            회의,
            처음.path("$항목.itemId"),
            처음.path<Number>("data.reviewVersion").toLong(),
            처음.path<Number>("$항목.revision").toLong(),
            "2026-12-01",
        ).statusCode(200)

        분석.화자_분리를_마친_잡을_만든다(회의.noteId)
        val 요청B = 분석.분석을_요청한다(회의)
        분석.콜백을_보낸다(요청B, 판2(TERMINAL, 관계(), 담당(할일.proposalId, null), runId = TSID.Factory.getTsid().toString()))
            .statusCode(204)

        분석.검토본을_조회한다(회의)
            .body("$항목.due", equalTo("2026-12-01"))
            .body("$항목.assignee.id", equalTo(회의.userId))
            .body("$항목.suggestedAssignment.due", equalTo("2026-10-09"))
    }

    /** heymoa-ai 는 요청마다 새로 실행하므로 요청 B 는 다른 [runId] 입니다. 요청 A 의 중간 · 종결 콜백은 같은 실행입니다. */
    private fun 판2(status: String, vararg regions: String, runId: String = RUN_ID) =
        """{"schemaVersion":2,"runId":"$runId","inputVersion":"v","status":"$status","regions":[${regions.joinToString(
            ",",
        )}]}"""

    private fun 요약(할일: String, 결정: String) =
        """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"$RESULT_ID","result":{""" +
            """"headline":"금요일 배포를 정했다",""" +
            """"decisions":[{"text":"금요일에 배포한다","proposals":[{"proposalId":"$결정","revision":1}]}],""" +
            """"sections":[{"ordinal":1,"title":"배포","agenda":null,""" +
            """"members":[{"proposalId":"$결정","revision":1},{"proposalId":"$할일","revision":1}],""" +
            """"description":[],"conclusions":[],"openItems":[]}]}}"""

    private fun 관계() = """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"$RESULT_ID",""" +
        """"result":{"projectRelations":[],"taskChanges":[]}}"""

    private fun 담당(할일: String, 담당자: String?) =
        """{"region":"ITEM_ENRICHMENT","status":"SUCCEEDED","resultVersion":"$RESULT_ID","result":{"assignments":[""" +
            """{"proposal":{"proposalId":"$할일","revision":1},""" +
            """"assignee":${담당자?.let { """{"type":"PARTICIPANT","participantType":"USER","id":"$it"}""" }},""" +
            """"due":"2026-10-09","citations":[]}]}}"""

    private companion object {
        const val RUNNING = "RUNNING"
        const val TERMINAL = "TERMINAL"
        val RUN_ID = TSID.Factory.getTsid().toString()
        val RESULT_ID = TSID.Factory.getTsid().toString()
    }
}
