package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.common.application.exception.AiResultInvalidException
import io.hypersistence.tsid.TSID
import jakarta.validation.Validation
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.module.kotlin.jacksonMapperBuilder
import java.time.LocalDate

class MeetingAnalysisCallbackReaderTest {
    private val mapper = jacksonMapperBuilder().findAndAddModules().build()
    private val validator = Validation.buildDefaultValidatorFactory().validator
    private val reader =
        MeetingAnalysisCallbackReader(mapper, MeetingAnalysisResponseReader(mapper, validator), validator)
    private val requestId = id()
    private val decision = id()
    private val insight = id()

    @Test
    fun `SUMMARY 를 형식 있는 결과로 읽어 명제 참조를 넘기고 영역 상태와 개요 글을 냅니다`() {
        val body = summaryCallback().toString()

        val summary =
            reader.read(requestId, body).results.getValue(MeetingAnalysisRegion.SUMMARY) as MeetingSummaryResult

        assertThat(summary.references.map { it.proposalId }).containsExactlyInAnyOrder(decision, insight)
        assertThat(reader.summary(body)?.status).isEqualTo(MeetingRegionStatus.SUCCEEDED)
        assertThat(reader.summary(body)?.relations).isNotNull()
        assertThat(reader.overview(body)).isEqualTo("배포를 정했다\n목요일 배포로 정했다")
    }

    @Test
    fun `클러스터와 문단의 번호가 짝이 안 맞거나 없는 번호를 가리키면 거절합니다`() {
        val breaks = listOf<(ObjectNode) -> Unit>(
            { (it["paragraphs"][0] as ObjectNode).put("ordinal", 2) },
            { (it["lead"][0]["clusters"] as ArrayNode).add(3) },
            {
                it.putArray("clusters")
                it.putArray("paragraphs")
                it.putArray("lead")
            },
            {
                it.putArray("clusters")
                it.putArray("paragraphs")
                it.putArray("lead")
                (it["headline"] as ObjectNode).putArray("clusters")
            },
        )
        breaks.forEach { breakSummary ->
            val body = summaryCallback()
            breakSummary(body["regions"][1]["result"] as ObjectNode)
            assertThat(rejected(body).fields).containsExactly("SUMMARY.ordinalsPaired")
        }
    }

    @Test
    fun `목록에 null 원소가 오면 500 이 아니라 그 원소 경로로 거절합니다`() {
        val lead = summaryCallback()
        (lead["regions"][1]["result"]["lead"] as ArrayNode).addNull()
        val members = summaryCallback()
        (members["regions"][1]["result"]["clusters"][0]["members"] as ArrayNode).insertNull(0)

        assertThat(rejected(lead).fields).containsExactly("SUMMARY.lead[1]")
        assertThat(rejected(members).fields).containsExactly("SUMMARY.clusters[0].members[0]")
    }

    @Test
    fun `RELATIONS 가 실패했는데 SUMMARY 가 성공이면 거절합니다`() {
        val body = summaryCallback()
        (body["regions"][0] as ObjectNode).apply {
            put("status", "FAILED")
            remove(listOf("resultVersion", "result"))
            putObject("error").put("code", "MODEL").put("message", "실패")
        }

        assertThat(rejected(body).rules).containsExactly(MeetingAnalysisRejectReason.SUMMARY_WITHOUT_RELATIONS)
    }

    @Test
    fun `RELATIONS 결과에 없는 관계 키를 가리키면 거절합니다`() {
        val body = summaryCallback()
        (body["regions"][1]["result"]["clusters"][0]["relations"][0] as ObjectNode).put("kind", "RESOLVES")

        assertThat(rejected(body).rules).containsExactly(MeetingAnalysisRejectReason.SUMMARY_RELATION_UNKNOWN)
    }

    @Test
    fun `모양이 깨진 필드는 영역 이름을 붙인 경로로 전부 모읍니다`() {
        val body = callback()
        val context = body["regions"][0]["result"]["contexts"][0] as ObjectNode
        val cited = context["citations"][0].asString()
        context.put("explanation", " ").putArray("citations").add(cited).add(cited)

        assertThat(rejected(body).fields).containsExactlyInAnyOrder(
            "RELATIONS.contexts[0].citationsDistinct",
            "RELATIONS.contexts[0].explanation",
        )
    }

    @Test
    fun `담당 참조 모양과 값·후보 동시 제시와 같은 명제의 담당 중복을 필드 경로로 거절합니다`() {
        val body = callback()
        val result = body["regions"][0]["result"] as ObjectNode
        val proposalId = id()
        val assignments = result.putArray("assignments")
        assignments.addObject().apply {
            putObject("proposal").put("proposalId", proposalId).put("revision", 1)
            putObject("assignee").put("type", "SPEAKER")
            putArray("assigneeCandidates")
            put("due", "2026-09-18")
            putArray("dueCandidates").add("2026-09-19")
            putArray("citations")
        }
        assignments.addObject().apply {
            putObject("proposal").put("proposalId", proposalId).put("revision", 1)
            putNull("assignee")
            putArray("assigneeCandidates")
            put("due", "2026-09-19")
            putArray("dueCandidates")
            putArray("citations")
        }

        assertThat(rejected(body).fields).containsExactlyInAnyOrder(
            "RELATIONS.assignmentsDistinct",
            "RELATIONS.assignments[0].assignee.shapeValid",
            "RELATIONS.assignments[0].candidatesOnlyWithoutValue",
        )
    }

    @Test
    fun `거절 메시지에는 분석 요청 ID 와 필드 경로만 남고 필드 값은 남지 않습니다`() {
        val body = callback()
        (body["regions"][0]["result"]["contexts"][0]["proposal"] as ObjectNode).put("revision", "비밀 맥락")

        val rejected = rejected(body)

        assertThat(rejected.fields).containsExactly("RELATIONS.contexts[0].proposal.revision")
        assertThat(rejected.message)
            .contains("analysisRequestId=$requestId", "RELATIONS.contexts[0].proposal.revision")
            .doesNotContain("비밀")
    }

    @Test
    fun `저장한 callback 원문을 다시 읽다 실패하면 AI 거절이 아니라 불변식 위반입니다`() {
        val broken = callback()
        (broken["regions"][0]["result"]["contexts"][0]["proposal"] as ObjectNode).put("revision", "비밀 맥락")

        for (stored in listOf("""{"requestId":""", broken.toString())) {
            assertThatThrownBy { reader.relations(stored) }
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageNotContaining("비밀")
        }
    }

    private fun rejected(body: ObjectNode) =
        catchThrowable { reader.read(requestId, body.toString()) } as AiResultInvalidException

    /** 인사이트가 결정을 뒷받침하는 RELATIONS 관계 하나와, 그 둘을 한 클러스터·문단으로 묶은 SUMMARY. */
    private fun summaryCallback(): ObjectNode {
        val d = """{"proposalId":"$decision","revision":1}"""
        val i = """{"proposalId":"$insight","revision":1}"""
        val key = """{"source":$i,"target":$d,"kind":"SUPPORTS_DECISION"}"""
        val relations = """{"contexts":[],"relations":[{"source":$i,"target":$d,"kind":"SUPPORTS_DECISION",""" +
            """"label":"뒷받침","definitionVersion":1,"reason":"근거","judgment":"PROPOSED",""" +
            """"citations":["${id()}"]}]}"""
        val summary = """{"clusters":[{"ordinal":1,"agenda":null,"center":$d,""" +
            """"members":[{"proposal":$d,"kind":"DECISION","uncertain":false},""" +
            """{"proposal":$i,"kind":"INSIGHT","uncertain":false}],"relations":[$key],"also":[],""" +
            """"signals":{"proposals":2,"conclusions":1,"open":0,"agendaSequence":null}}],""" +
            """"headline":{"text":"배포를 정했다","clusters":[1]},""" +
            """"lead":[{"text":"목요일 배포로 정했다","clusters":[1]}],""" +
            """"paragraphs":[{"ordinal":1,"topic":"배포",""" +
            """"slots":{"decisions":[{"proposal":$d,"insights":[$i]}],"actions":[],"issues":[],"observations":[]},""" +
            """"sentences":[{"text":"목요일에 배포한다","proposals":[$d],"relations":[$key]}],"open":[]}]}"""
        return mapper.createObjectNode().apply {
            put("requestId", requestId).put("runId", id()).put("noteId", id()).put("projectId", id())
            put("inputVersion", "v1").put("status", "TERMINAL")
            putArray("requestedRegions").add("RELATIONS").add("SUMMARY")
            putArray("regions").apply {
                addObject().put("region", "RELATIONS").put("status", "SUCCEEDED").put("resultVersion", id())
                    .set("result", mapper.readTree(relations))
                addObject().put("region", "SUMMARY").put("status", "SUCCEEDED").put("resultVersion", id())
                    .set("result", mapper.readTree(summary))
            }
        }
    }

    private fun callback(): ObjectNode = mapper.createObjectNode().apply {
        put("requestId", requestId).put("runId", id()).put("noteId", id()).put("projectId", id())
        put("inputVersion", "v1").put("status", "TERMINAL")
        putArray("requestedRegions").add("RELATIONS")
        putArray("regions").addObject().apply {
            put("region", "RELATIONS").put("status", "SUCCEEDED").put("resultVersion", id())
            putObject("result").apply {
                putArray("relations")
                putArray("contexts").addObject().apply {
                    putObject("proposal").put("proposalId", id()).put("revision", 1)
                    put("explanation", "맥락").put("judgment", "PROPOSED")
                    putArray("citations").add(id())
                }
            }
        }
    }

    @Test
    fun `판 2 콜백은 안건 요약 · 프로젝트 대비 · 담당 결과로 읽고 개요는 헤드라인과 결정 문장이다`() {
        val body = v2Callback().toString()

        val results = reader.read(requestId, body).results
        val summary = results.getValue(MeetingAnalysisRegion.SUMMARY) as MeetingAgendaSummaryResult
        val links = results.getValue(MeetingAnalysisRegion.RELATIONS) as MeetingRelationsResult
        val enrichment = results.getValue(MeetingAnalysisRegion.ITEM_ENRICHMENT) as MeetingItemEnrichmentResult

        assertThat(summary.references.map { it.proposalId }).containsExactlyInAnyOrder(decision, insight)
        assertThat(links.relations).isEmpty()
        assertThat(enrichment.assignments.single().due).isEqualTo(LocalDate.of(2026, 10, 8))
        assertThat(reader.overview(body)).isEqualTo("배포를 정했다\n목요일 배포로 정했다")
        assertThat(reader.relations(body)?.projectRelations).isEmpty()
    }

    @Test
    fun `판 2 봉투에 옛 요청 식별 칸이 있으면 거절한다`() {
        val body = v2Callback().put("requestId", requestId)

        assertThat(rejected(body).fields).containsExactly("envelopeOfItsSchema")
    }

    @Test
    fun `판 2 요약 문장이 명제를 가리키지 않으면 거절한다`() {
        val body = v2Callback()
        (body["regions"][0]["result"]["decisions"][0]["proposals"] as ArrayNode).removeAll()

        assertThat(rejected(body).fields).containsExactly("SUMMARY.decisions[0].proposals")
    }

    private fun v2Callback(): ObjectNode = mapper.readTree(
        """
        {"schemaVersion":2,"runId":"${id()}","inputVersion":"v","status":"TERMINAL","regions":[
          {"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"${id()}","result":{
            "headline":"배포를 정했다",
            "decisions":[{"text":"목요일 배포로 정했다","proposals":[{"proposalId":"$decision","revision":1}]}],
            "sections":[{"ordinal":1,"title":"배포","agenda":null,
              "members":[{"proposalId":"$decision","revision":1},{"proposalId":"$insight","revision":1}],
              "description":[],"conclusions":[],"openItems":[]}]}},
          {"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"${id()}","result":{
            "projectRelations":[],"taskChanges":[]}},
          {"region":"ITEM_ENRICHMENT","status":"SUCCEEDED","resultVersion":"${id()}","result":{
            "assignments":[{"proposal":{"proposalId":"$decision","revision":1},"assignee":null,
              "due":"2026-10-08","citations":[]}]}}
        ]}
        """.trimIndent(),
    ) as ObjectNode

    private fun id() = TSID.Factory.getTsid().toString()
}
