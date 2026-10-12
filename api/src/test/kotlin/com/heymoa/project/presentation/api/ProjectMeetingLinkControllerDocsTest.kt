package com.heymoa.project.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.project.application.GetProjectMeetingLinksService
import com.heymoa.support.docs.AbstractDocsTest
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
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class ProjectMeetingLinkControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var getLinks: GetProjectMeetingLinksService

    @Test
    @WithMockMember
    fun `프로젝트의 회의 간 연결을 조회한다`() {
        every { getLinks(DocsFixtures.MEMBER_ID, DocsFixtures.PROJECT_ID, null) } returns ProjectMeetingLinkDocs.result

        mockMvc.perform(
            get("/v1/projects/{projectId}/meeting-links", DocsFixtures.PROJECT_ID).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.meetingLinks[0].kind").value("SUPERSEDES"))
            .andDo(
                document(
                    identifier = "getProjectMeetingLinks_Success",
                    resourceDetails = ProjectMeetingLinkDocs.resource("회의 간 연결 조회", "ProjectMeetingLinksResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("projectId", "프로젝트 id", DocsFixtures.PROJECT_ID)),
                        queryParameters(ProjectMeetingLinkDocs.noteIdQuery()),
                        responseFields(*ProjectMeetingLinkDocs.response()),
                    ),
                ),
            )
    }
}
