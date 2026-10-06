@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.proposal.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.AppendRelationEventsService
import com.heymoa.proposal.application.GetRelationEventsService
import com.heymoa.proposal.application.dto.AppendRelationEventsCommand
import com.heymoa.proposal.application.dto.RelationAppendResult
import com.heymoa.proposal.application.dto.RelationEventPage
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventRejectReason
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.proposal.domain.RelationOrigin
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalRelationEventControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var appendService: AppendRelationEventsService

    @Autowired
    private lateinit var getService: GetRelationEventsService

    @Test
    fun `판정 바퀴의 사건을 덧붙이고 사건마다 결과를 돌려준다`() {
        every { appendService(COMMAND) } returns listOf(
            RelationAppendResult.applied(12),
            RelationAppendResult.rejected(RelationEventRejectReason.UNKNOWN_REVISION),
        )

        mockMvc.perform(
            post("/internal/v1/notes/{noteId}/relation-events", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(REQUEST_BODY),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.results[0].status").value("APPLIED"))
            .andExpect(jsonPath("$.data.results[0].sequence").value(12))
            .andExpect(jsonPath("$.data.results[1].reason").value("UNKNOWN_REVISION"))
            .andDo(
                document(
                    identifier = "appendRelationEvents_Success",
                    resourceDetails = appendResource("RelationAppendResultsResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        requestFields(
                            tsidField("cycleKey", "판정 바퀴 식별자. 같은 노트 · 같은 값으로 다시 보내면 첫 응답을 그대로 돌려준다", CYCLE_KEY),
                            fieldWithPath("events").description("바퀴 하나의 사건. 1건 이상, 보낸 순서대로 순번을 받는다")
                                .docsField(JsonFieldType.ARRAY),
                            *eventFields("events[]").toTypedArray(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.results").description("보낸 사건과 같은 순서로 하나씩")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath(
                                    "data.results[].status",
                                ).description("적용했으면 APPLIED, 원장에 넣지 않았으면 REJECTED")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = RelationAppendStatus.entries.map { it.name },
                                        example = "APPLIED",
                                    ),
                                fieldWithPath("data.results[].sequence").optional()
                                    .description("받은 순번. REJECTED 면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 1,
                                        example = 12,
                                    ),
                                fieldWithPath("data.results[].reason").optional()
                                    .description(
                                        "거절 사유. APPLIED 면 null. UNKNOWN_REVISION 은 끝점 판이 그 노트 명제 이력에 없음(현재 판인지는 보지 않음), SAME_PROPOSAL 은 두 끝점이 같은 명제",
                                    )
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        contractRequired = true,
                                        enumValues = RelationEventRejectReason.entries.map { it.name },
                                        example = "UNKNOWN_REVISION",
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `바퀴 키가 TSID 가 아니거나 사건이 비거나 받지 않는 종류면 400 이다`() {
        mockMvc.perform(
            post("/internal/v1/notes/{noteId}/relation-events", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"cycleKey":"short","events":[]}"""),
        )
            .andExpect(status().isBadRequest)
            .andDo(
                document(
                    identifier = "appendRelationEvents_BadRequest",
                    resourceDetails = appendResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
        mockMvc.perform(
            post("/internal/v1/notes/{noteId}/relation-events", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(REQUEST_BODY.replace("\"ASSERTED\"", "\"REJUDGED\"")),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { appendService(any()) }
    }

    @Test
    fun `원장을 순번 뒤부터 이어 읽는다`() {
        every { getService(DocsFixtures.NOTE_ID, 11, 100) } returns RelationEventPage(listOf(EVENT), 12)

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/relation-events", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .queryParam("since", "11")
                .queryParam("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.events[0].sequence").value(12))
            .andExpect(jsonPath("$.data.events[0].origin.kind").value("SUPPORTS"))
            .andExpect(jsonPath("$.data.nextSince").value(12))
            .andDo(
                document(
                    identifier = "getRelationEvents_Success",
                    resourceDetails = listResource("RelationEventsResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        queryParameters(
                            parameterWithName("since").description("이 순번을 빼고 뒤부터. 처음 읽을 때는 0, 기본 0")
                                .docsParameter(optional = true, format = "int64", minimum = 0, example = 11),
                            parameterWithName("limit").description("반환 건수. 1..500, 기본 100")
                                .docsParameter(
                                    optional = true,
                                    format = "int32",
                                    minimum = 1,
                                    maximum = 500,
                                    example = 100,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.events").description("순번 오름차순 사건").docsField(JsonFieldType.ARRAY),
                                fieldWithPath("data.events[].sequence").description("노트 안 순번. 1부터 빈틈 없이 늘어난다")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 12),
                                *eventFields("data.events[]").toTypedArray(),
                                fieldWithPath("data.nextSince").optional()
                                    .description("다음 쪽을 읽을 since. 마지막 쪽이면 null")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "int64",
                                        minimum = 1,
                                        example = 12,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `없는 노트면 404 다`() {
        every { getService(DocsFixtures.NOTE_ID, 0, 100) } throws NoteNotFoundException()

        mockMvc.perform(
            get("/internal/v1/notes/{noteId}/relation-events", DocsFixtures.NOTE_ID)
                .header(TOKEN_HEADER, INTERNAL_TOKEN)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getRelationEvents_NoteNotFoundException",
                    resourceDetails = listResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun eventFields(prefix: String): List<FieldDescriptor> = listOf(
        fieldWithPath(
            "$prefix.type",
        ).description("사건 종류. ASSERTED 는 관계를 열고, INVALIDATED · WITHDRAWN 은 닫고, FLAGGED · DIFF_FOR_REVIEW 는 이력으로만 남는다")
            .docsField(
                JsonFieldType.STRING,
                enumValues = RelationEventType.entries.map {
                    it.name
                },
                example = "ASSERTED",
            ),
        fieldWithPath("$prefix.actor").description("사건을 낸 쪽")
            .docsField(JsonFieldType.STRING, enumValues = RelationEventActor.entries.map { it.name }, example = "AI"),
        *endpointFields("$prefix.source", "출발 명제 판. 판정 당시 판").toTypedArray(),
        *endpointFields("$prefix.target", "도착 명제 판. 판정 당시 판").toTypedArray(),
        fieldWithPath("$prefix.kind").description("관계 종류. heymoa-ai 정책의 이름 그대로")
            .docsField(JsonFieldType.STRING, minLength = 1, example = "SUPPORTS"),
        fieldWithPath("$prefix.definitionVersion").description("관계 정의 버전")
            .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 1),
        fieldWithPath("$prefix.label").description("화면에 보일 관계 이름")
            .docsField(JsonFieldType.STRING, minLength = 1, example = "뒷받침"),
        fieldWithPath("$prefix.reason").optional().description("heymoa-ai 가 남긴 근거 식별자 · 사유. 서버는 그대로 담아 돌려준다")
            .docsField(JsonFieldType.STRING, nullable = true, example = "sequence:8"),
        fieldWithPath("$prefix.origin").optional().description("병합으로 옮겨 온 관계의 원래 끝점. 기록만 하고 대조하지 않는다")
            .docsField(JsonFieldType.OBJECT, nullable = true),
        *endpointFields("$prefix.origin.source", "원래 출발 명제 판").map { it.optional() }.toTypedArray(),
        *endpointFields("$prefix.origin.target", "원래 도착 명제 판").map { it.optional() }.toTypedArray(),
        fieldWithPath("$prefix.origin.kind").optional().description("원래 관계 종류")
            .docsField(JsonFieldType.STRING, minLength = 1, example = "SUPPORTS"),
    )

    private fun endpointFields(prefix: String, description: String): List<FieldDescriptor> = listOf(
        fieldWithPath(prefix).description(description).docsField(JsonFieldType.OBJECT),
        tsidField("$prefix.proposalId", "명제 식별자", SOURCE_ID),
        fieldWithPath("$prefix.revision").description("판 번호")
            .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 1),
    )

    private fun noteIdParameter() = tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)

    private fun appendResource(responseSchema: String) = resourceDetails()
        .tag("Relations")
        .summary("AI 내부 — 회의 안 관계 사건 덧붙이기")
        .description(APPEND_DESCRIPTION)
        .requestSchema(Schema("AppendRelationEventsRequest"))
        .responseSchema(Schema(responseSchema))

    private fun listResource(responseSchema: String) = resourceDetails()
        .tag("Relations")
        .summary("AI 내부 — 회의 안 관계 사건 이어 읽기")
        .description("heymoa-ai 가 원장을 순번 뒤부터 이어 읽는다. 적용된 사건만 있다. X-Internal-Token 필요.")
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
        private const val CYCLE_KEY = "0K9GVJT2C4Q2E"
        private const val SOURCE_ID = "0K9GVJT2C4Q2A"
        private const val TARGET_ID = "0K9GVJT2C4Q2B"
        private const val APPEND_DESCRIPTION =
            "heymoa-ai 가 판정 바퀴 하나의 사건을 원장에 덧붙인다. 노트를 잠그고 사건마다 끝점 판이 명제 이력에 있는지 보고 순번을 매긴다. 묶음 전체를 거절하지 않고 사건마다 결과를 낸다. 커밋 뒤 열림이 바뀐 관계를 노트 토픽 RelationChanged 로 알린다. X-Internal-Token 필요."
        private val REQUEST_BODY = """
            {"cycleKey":"$CYCLE_KEY","events":[
              {"type":"ASSERTED","actor":"AI","source":{"proposalId":"$SOURCE_ID","revision":1},
               "target":{"proposalId":"$TARGET_ID","revision":2},"kind":"SUPPORTS","definitionVersion":1,
               "label":"뒷받침","reason":"sequence:8",
               "origin":{"source":{"proposalId":"$SOURCE_ID","revision":1},"target":{"proposalId":"$TARGET_ID","revision":1},"kind":"SUPPORTS"}},
              {"type":"INVALIDATED","actor":"AI","source":{"proposalId":"$SOURCE_ID","revision":9},
               "target":{"proposalId":"$TARGET_ID","revision":1},"kind":"SUPPORTS","definitionVersion":1,"label":"뒷받침"}
            ]}
        """.trimIndent()
        private val ORIGIN = RelationOrigin(ProposalKey(SOURCE_ID, 1), ProposalKey(TARGET_ID, 1), "SUPPORTS")
        private val ASSERTED = RelationEventDraft(
            RelationEventType.ASSERTED,
            RelationEventActor.AI,
            ProposalKey(SOURCE_ID, 1),
            ProposalKey(TARGET_ID, 2),
            "SUPPORTS",
            1,
            "뒷받침",
            "sequence:8",
            ORIGIN,
        )
        private val COMMAND = AppendRelationEventsCommand(
            DocsFixtures.NOTE_ID,
            CYCLE_KEY,
            listOf(
                ASSERTED,
                ASSERTED.copy(
                    type = RelationEventType.INVALIDATED,
                    source = ProposalKey(SOURCE_ID, 9),
                    target = ProposalKey(TARGET_ID, 1),
                    reason = null,
                    origin = null,
                ),
            ),
        )
        private val EVENT = RelationEvent.create(DocsFixtures.NOTE_ID, 12, CYCLE_KEY, ASSERTED)
    }
}
