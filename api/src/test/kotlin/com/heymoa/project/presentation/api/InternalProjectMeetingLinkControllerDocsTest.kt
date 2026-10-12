package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.project.application.ProjectMeetingLinksHandler
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalProjectMeetingLinkControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var links: ProjectMeetingLinksHandler

    @Test
    fun `채팅이 한 노트 둘레의 회의 간 연결을 읽는다`() {
        every { links.read(DocsFixtures.PROJECT_ID, DocsFixtures.NOTE_ID) } returns ProjectMeetingLinkDocs.result

        mockMvc.perform(
            get("/internal/v1/projects/{projectId}/meeting-links", DocsFixtures.PROJECT_ID)
                .header("X-Internal-Token", "test-internal-token")
                .queryParam("noteId", DocsFixtures.NOTE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.agendaLinks[0].target.agendaId").value("0K9GVJT2C4A01"))
            .andDo(
                document(
                    identifier = "getInternalProjectMeetingLinks_Success",
                    resourceDetails = ProjectMeetingLinkDocs.resource("채팅용 회의 간 연결 조회", "ProjectMeetingLinksResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "프로젝트 id", DocsFixtures.PROJECT_ID)),
                        queryParameters(ProjectMeetingLinkDocs.noteIdQuery()),
                        responseFields(*ProjectMeetingLinkDocs.response()),
                    ),
                ),
            )
    }
}
