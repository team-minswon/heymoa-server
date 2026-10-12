package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.ReadNoteAgendasService
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NoteAgendaControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var readAgendas: ReadNoteAgendasService

    @Test
    @WithMockMember
    fun `노트의 안건 목록을 조회한다`() {
        every { readAgendas(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns NoteAgendaDocs.result

        mockMvc.perform(get("/v1/notes/{noteId}/agendas", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agendas[0].agendaId").value(NoteAgendaDocs.AGENDA_ID))
            .andDo(
                document(
                    identifier = "getNoteAgendas_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notes")
                        .summary("노트 안건 목록 조회")
                        .description(
                            "회의 중에는 ai 확정이 2~3분마다, 회의 뒤에는 분석이 목록을 통째로 바꾼다. 바뀌면 노트 토픽 " +
                                "agendas.changed 가 오고 화면은 이 경로를 다시 읽는다. 회의 중과 회의 뒤가 같은 모양이다.",
                        )
                        .responseSchema(Schema("NoteAgendasResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *NoteAgendaDocs.responseFields().toTypedArray(),
                            )
                                .toTypedArray(),
                        ),
                    ),
                ),
            )
    }
}
