package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.CreateNoteAgendaService
import com.heymoa.note.application.DeleteNoteAgendaService
import com.heymoa.note.application.GetNoteAgendasService
import com.heymoa.note.application.UpdateNoteAgendaService
import com.heymoa.note.application.dto.NoteAgendaResult
import com.heymoa.note.application.exception.NoteAgendaFrozenException
import com.heymoa.note.application.exception.NoteAgendaNotFoundException
import com.heymoa.note.domain.NoteAgenda
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import org.junit.jupiter.api.Test
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

@WebMvcTest(NoteAgendaController::class)
class NoteAgendaControllerDocsTest : AbstractDocsTest() {
    @MockkBean private lateinit var getAgendas: GetNoteAgendasService

    @MockkBean private lateinit var createAgenda: CreateNoteAgendaService

    @MockkBean private lateinit var updateAgenda: UpdateNoteAgendaService

    @MockkBean private lateinit var deleteAgenda: DeleteNoteAgendaService

    private val note = DocsFixtures.NOTE_ID
    private val member = DocsFixtures.MEMBER_ID
    private val agendaId = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    private val agendas = "/v1/notes/{noteId}/agendas"
    private val agenda = "$agendas/{agendaId}"
    private val body = """{"content":"배포 일정 확인"}"""
    private val description = "노트 멤버가 회의 전·중에 사전 안건을 만들고 고치고 지운다. 회의가 끝나면 쓰기는 409 MEETING_ALREADY_ENDED 다. " +
        "안건은 회의 분석 요청의 입력으로만 쓰이고 검토본·프로젝트 지식에 들어가지 않는다."

    @Test
    @WithMockMember
    fun `사전 안건 목록을 조회한다`() {
        every { getAgendas(member, note) } returns listOf(result())

        mockMvc.perform(get(agendas, note).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agendas[0].agendaId").value(agendaId))
            .andDo(
                document(
                    identifier = "getNoteAgendas_Success",
                    resourceDetails = resource("사전 안건 목록 조회", responseSchema = "NoteAgendaListResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath(
                                    "data.agendas",
                                ).description("만든 순서의 사전 안건").docsField(JsonFieldType.ARRAY),
                                *agendaFields("data.agendas[]").toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `사전 안건을 만든다`() {
        every { createAgenda(member, note, "배포 일정 확인") } returns result()

        performWrite(post(agendas, note))
            .andExpect(status().isCreated)
            .andDo(
                document(
                    identifier = "createNoteAgenda_Success",
                    resourceDetails = resource("사전 안건 생성", "NoteAgendaRequest", "NoteAgendaResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        requestFields(contentField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*agendaFields("data").toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `사전 안건을 고친다`() {
        every { updateAgenda(member, note, agendaId, "배포 일정 확인") } returns result()

        performWrite(put(agenda, note, agendaId))
            .andExpect(status().isOk)
            .andDo(
                document(
                    identifier = "updateNoteAgenda_Success",
                    resourceDetails = resource("사전 안건 수정", "NoteAgendaRequest", "NoteAgendaResponse"),
                    snippets = arrayOf(
                        pathParameters(*agendaParameters().toTypedArray()),
                        requestFields(contentField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*agendaFields("data").toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `사전 안건을 지운다`() {
        every { deleteAgenda(member, note, agendaId) } just Runs

        mockMvc.perform(delete(agenda, note, agendaId))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteNoteAgenda_Success",
                    resourceDetails = resource("사전 안건 삭제"),
                    snippets = arrayOf(pathParameters(*agendaParameters().toTypedArray())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `회의가 끝난 노트의 쓰기와 없는 안건과 빈 내용을 구분해 응답한다`() {
        every { createAgenda(any(), any(), any()) } throws NoteAgendaFrozenException()
        performWrite(post(agendas, note)).andDocumentError(
            409,
            "MEETING_ALREADY_ENDED",
            "createNoteAgenda_NoteAgendaFrozenException",
            "사전 안건 생성",
            listOf(noteParameter()),
        )

        every { updateAgenda(any(), any(), any(), any()) } throws NoteAgendaNotFoundException()
        performWrite(put(agenda, note, agendaId)).andDocumentError(
            404,
            "NOT_FOUND",
            "updateNoteAgenda_NoteAgendaNotFoundException",
            "사전 안건 수정",
            agendaParameters(),
        )

        mockMvc.perform(
            post(agendas, note).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"content":" "}"""),
        ).andDocumentError(400, "BAD_REQUEST", "createNoteAgenda_BadRequest", "사전 안건 생성", listOf(noteParameter()))

        // **안건은 저장 전에 정규화하지 않는다.** 이름·제목과 달리 받은 값이 그대로 컬럼에 들어가므로
        // 길이를 **원문 기준**으로 막아야 한다. `trim()` 뒤 길이로 재면 공백 하나 붙은 상한값이
        // DTO 를 통과해 DB 에서 터지고, 그건 400 이 아니라 500 + ERROR 다.
        for (
        content in listOf(
            "　",
            "\u00A0",
            "가".repeat(NoteAgenda.MAX_CONTENT_LENGTH + 1),
            " " + "가".repeat(NoteAgenda.MAX_CONTENT_LENGTH),
        )
        ) {
            mockMvc.perform(
                post(agendas, note).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                    .content("""{"content":"$content"}"""),
            ).andExpect(status().isBadRequest)
        }
    }

    private fun performWrite(
        builder: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder,
    ): ResultActions = mockMvc.perform(
        builder.contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(body),
    )

    private fun ResultActions.andDocumentError(
        status: Int,
        code: String,
        identifier: String,
        summary: String,
        pathParameters: List<ParameterDescriptor>,
    ): ResultActions = andExpect(status().`is`(status))
        .andExpect(jsonPath("$.error.code").value(code))
        .andDo(
            document(
                identifier = identifier,
                resourceDetails = resource(summary, "NoteAgendaRequest", "AppErrorResponse"),
                snippets = buildList<Snippet> {
                    add(pathParameters(*pathParameters.toTypedArray()))
                    add(requestFields(contentField()))
                    add(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()))
                }.toTypedArray(),
            ),
        )

    private fun resource(summary: String, requestSchema: String? = null, responseSchema: String? = null) =
        resourceDetails()
            .tag("Notes")
            .summary(summary)
            .description(description)
            .apply {
                requestSchema?.let { requestSchema(Schema(it)) }
                responseSchema?.let { responseSchema(Schema(it)) }
            }

    private fun contentField(): FieldDescriptor = fieldWithPath("content")
        .description("안건 내용. 공백만일 수 없다")
        .docsField(JsonFieldType.STRING, example = "배포 일정 확인", minLength = 1)

    private fun agendaFields(prefix: String): List<FieldDescriptor> = listOf(
        tsidField("$prefix.agendaId", "사전 안건의 13자리 TSID", agendaId),
        fieldWithPath("$prefix.content").description("안건 내용")
            .docsField(JsonFieldType.STRING, example = "배포 일정 확인", minLength = 1),
        tsidField("$prefix.createdBy", "만든 사람의 사용자 ID", member),
        instantField("$prefix.createdAt", "만든 시각"),
    )

    private fun noteParameter(): ParameterDescriptor = tsidParameter("noteId", "노트의 13자리 TSID", note)

    private fun agendaParameters(): List<ParameterDescriptor> =
        listOf(noteParameter(), tsidParameter("agendaId", "사전 안건의 13자리 TSID", agendaId))

    private fun result() = NoteAgendaResult(
        agendaId,
        "배포 일정 확인",
        member,
        Instant.parse(DocsFixtures.OCCURRED_AT.toString()),
    )
}
