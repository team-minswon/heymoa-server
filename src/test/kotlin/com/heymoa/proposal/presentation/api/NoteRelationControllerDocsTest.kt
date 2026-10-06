package com.heymoa.proposal.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.GetNoteRelationsService
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NoteRelationControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getNoteRelationsService: GetNoteRelationsService

    @Test
    @WithMockMember
    fun `지금 열린 회의 안 관계를 조회한다`() {
        val draft = RelationEventDraft(
            RelationEventType.ASSERTED,
            RelationEventActor.AI,
            ProposalKey(SOURCE_ID, 1),
            ProposalKey(TARGET_ID, 2),
            "SUPPORTS",
            1,
            "뒷받침",
            null,
            null,
        )
        every { getNoteRelationsService(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns
            listOf(RelationEvent.create(DocsFixtures.NOTE_ID, 3, "0K9GVJT2C4Q2E", draft))

        perform()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.relations[0].source.proposalId").value(SOURCE_ID))
            .andExpect(jsonPath("$.data.relations[0].label").value("뒷받침"))
            .andDo(
                document(
                    identifier = "getNoteRelations_Success",
                    resourceDetails = resource("NoteRelationsResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.relations").description("관계 키(양 끝 명제 · 종류)마다 지금 열린 관계. 연 순서")
                                    .docsField(JsonFieldType.ARRAY),
                                fieldWithPath(
                                    "data.relations[].source",
                                ).description("출발 명제. 판은 관계를 연 판정 당시 판이라 명제에는 proposalId 로 붙인다")
                                    .docsField(JsonFieldType.OBJECT),
                                tsidField("data.relations[].source.proposalId", "출발 명제 식별자", SOURCE_ID),
                                fieldWithPath("data.relations[].source.revision").description("판정 당시 판")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 1),
                                fieldWithPath("data.relations[].target").description("도착 명제. 판은 판정 당시 판")
                                    .docsField(JsonFieldType.OBJECT),
                                tsidField("data.relations[].target.proposalId", "도착 명제 식별자", TARGET_ID),
                                fieldWithPath("data.relations[].target.revision").description("판정 당시 판")
                                    .docsField(JsonFieldType.NUMBER, format = "int64", minimum = 1, example = 2),
                                fieldWithPath("data.relations[].kind").description("관계 종류")
                                    .docsField(JsonFieldType.STRING, minLength = 1, example = "SUPPORTS"),
                                fieldWithPath("data.relations[].label").description("화면에 보일 관계 이름")
                                    .docsField(JsonFieldType.STRING, minLength = 1, example = "뒷받침"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `노트가 없으면 404 다`() {
        every { getNoteRelationsService(any(), any()) } throws NoteNotFoundException()

        perform()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getNoteRelations_NoteNotFoundException",
                    resourceDetails = resource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun perform() =
        mockMvc.perform(get("/v1/notes/{noteId}/relations", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON))

    private fun noteIdParameter() = tsidParameter("noteId", "노트 식별자", DocsFixtures.NOTE_ID)

    private fun resource(responseSchema: String) = resourceDetails()
        .tag("Relations")
        .summary("회의 안 관계 조회")
        .description(
            "노트 멤버가 지금 열린 회의 안 관계를 조회한다. 입장 · 재연결 때 읽고, 그 뒤로는 노트 토픽 RelationChanged 를 받으면 다시 읽는다.",
        )
        .responseSchema(Schema(responseSchema))

    companion object {
        private const val SOURCE_ID = "0K9GVJT2C4Q2A"
        private const val TARGET_ID = "0K9GVJT2C4Q2B"
    }
}
