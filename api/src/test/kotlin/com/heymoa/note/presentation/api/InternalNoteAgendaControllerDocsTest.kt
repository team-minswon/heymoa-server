package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.application.SettleNoteAgendasService
import com.heymoa.note.application.exception.InvalidNoteAgendasException
import com.heymoa.note.application.exception.NoteAgendasClosedException
import com.heymoa.note.domain.AgendaSettlement
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalNoteAgendaControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var agendas: NoteAgendasHandler

    @Autowired private lateinit var settle: SettleNoteAgendasService

    private val path = "/internal/v1/notes/{noteId}/agendas"
    private val note = DocsFixtures.NOTE_ID

    @Test
    fun `확정의 출발점으로 안건 목록을 읽는다`() {
        every { agendas.read(note) } returns NoteAgendaDocs.result

        mockMvc.perform(get(path, note).header(TOKEN_HEADER, INTERNAL_TOKEN).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.asOfSequence").value(42))
            .andDo(
                document(
                    identifier = "getInternalNoteAgendas_Success",
                    resourceDetails = resource("확정 출발점 안건 목록 조회", null, "NoteAgendasResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        responseFields(*success()),
                    ),
                ),
            )
    }

    @Test
    fun `회의 중 확정으로 안건 목록을 통째로 바꾼다`() {
        every { settle(note, DRAFTS, 42) } returns NoteAgendaDocs.result

        perform(BODY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agendas[0].agendaId").value(NoteAgendaDocs.AGENDA_ID))
            .andDo(
                document(
                    identifier = "settleNoteAgendas_Success",
                    resourceDetails = resource("회의 중 안건 확정", "SettleNoteAgendasRequest", "NoteAgendasResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        requestFields(
                            fieldWithPath("asOfSequence").optional()
                                .description("이 확정이 반영한 마지막 발화 sequence")
                                .docsField(JsonFieldType.NUMBER, nullable = true, example = 42, minimum = 0),
                            fieldWithPath("agendas").description("안건 목록 전체. 목록에 없는 명제는 소속이 없다")
                                .docsField(JsonFieldType.ARRAY),
                            fieldWithPath("agendas[].agendaId").optional()
                                .description("이어 쓰는 안건의 id. 직전 목록에 있어야 한다")
                                .docsField(JsonFieldType.STRING, nullable = true, example = NoteAgendaDocs.AGENDA_ID),
                            fieldWithPath("agendas[].ref").optional()
                                .description("새 안건의 요청 안 임시 참조. 회의 중 확정에서는 비워도 된다")
                                .docsField(JsonFieldType.STRING, nullable = true, example = "a1", maxLength = 100),
                            fieldWithPath("agendas[].title").description("안건 제목")
                                .docsField(JsonFieldType.STRING, example = "배포 일정", minLength = 1, maxLength = 1000),
                            fieldWithPath("agendas[].completed").description("완료 여부")
                                .docsField(JsonFieldType.BOOLEAN, example = false),
                            fieldWithPath("agendas[].proposalIds").description("소속 명제 id. 명제 하나는 안건 하나에만")
                                .docsField(JsonFieldType.ARRAY),
                        ),
                        responseFields(*success()),
                    ),
                ),
            )
    }

    @Test
    fun `끝난 회의와 규칙을 어긴 확정과 빈 제목을 구분해 응답한다`() {
        every { settle(any(), any(), any()) } throws NoteAgendasClosedException()
        perform(BODY).andDocumentError(409, "MEETING_ALREADY_ENDED", "settleNoteAgendas_NoteAgendasClosedException")

        every { settle(any(), any(), any()) } throws
            InvalidNoteAgendasException(listOf(AgendaSettlement.Rule.PROPOSAL_IN_TWO_AGENDAS))
        perform(BODY).andDocumentError(400, "BAD_REQUEST", "settleNoteAgendas_InvalidNoteAgendasException")

        perform(BODY.replace("배포 일정", " ")).andExpect(status().isBadRequest)
        verify(exactly = 2) { settle(any(), any(), any()) }
    }

    private fun perform(body: String): ResultActions = mockMvc.perform(
        put(path, note)
            .header(TOKEN_HEADER, INTERNAL_TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun ResultActions.andDocumentError(status: Int, code: String, identifier: String): ResultActions =
        andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = identifier,
                    resourceDetails = resource("회의 중 안건 확정", "SettleNoteAgendasRequest", "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

    private fun success() =
        AppResponseDocumentation.successResponseFields(*NoteAgendaDocs.responseFields().toTypedArray()).toTypedArray()

    private fun noteParameter() = tsidParameter("noteId", "노트의 13자리 TSID", note)

    private fun resource(summary: String, requestSchema: String?, responseSchema: String) = resourceDetails()
        .tag("Notes")
        .summary(summary)
        .description(
            "ai 확정 일꾼이 직전 안건 목록을 출발점으로 읽고, 확정 결과로 목록을 통째로 바꾼다. 이어 쓰는 안건은 agendaId 를 " +
                "싣고 새 안건은 비운다. 회의가 끝난 노트도 회의 뒤 분석 callback 이 안건을 쓰기 전까지는 받고, 쓴 뒤에는 " +
                "0개로 확정했어도 409 다. 규칙을 어기면(이 노트의 명제가 아님·명제가 두 안건에 속함 등) 요청 전체가 400 이다.",
        )
        .apply {
            requestSchema?.let { requestSchema(Schema(it)) }
            responseSchema(Schema(responseSchema))
        }

    companion object {
        private const val TOKEN_HEADER = "X-Internal-Token"
        private const val INTERNAL_TOKEN = "test-internal-token"
        private val BODY = """
            {"asOfSequence":42,"agendas":[{"agendaId":"${NoteAgendaDocs.AGENDA_ID}","ref":null,"title":"배포 일정",
            "completed":false,"proposalIds":["${NoteAgendaDocs.PROPOSAL_ID}"]}]}
        """.trimIndent()
        private val DRAFTS = listOf(
            AgendaSettlement.Draft(NoteAgendaDocs.AGENDA_ID, null, "배포 일정", false, listOf(NoteAgendaDocs.PROPOSAL_ID)),
        )
    }
}
