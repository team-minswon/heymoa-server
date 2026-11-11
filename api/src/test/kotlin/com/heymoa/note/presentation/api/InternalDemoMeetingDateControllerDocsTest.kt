package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.SetDemoMeetingDateService
import com.heymoa.note.application.exception.DemoMeetingDateConflictException
import com.heymoa.note.application.exception.DemoMeetingDateInvalidException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class InternalDemoMeetingDateControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var setDate: SetDemoMeetingDateService

    private val path = "/internal/v1/notes/{noteId}/demo-date"
    private val note = DocsFixtures.NOTE_ID
    private val workspace = DocsFixtures.WORKSPACE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val at = Instant.parse("2026-11-02T01:00:00Z")
    private val body get() = """{"userId":"$user","workspaceId":"$workspace","startedAt":"$at"}"""

    @Test
    fun `내부 토큰으로 허용 공간 관리자의 시작 전 업무 날짜를 지정한다`() {
        every { setDate(user, workspace, note, at) } returns at
        perform(body).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.noteId").value(note))
            .andExpect(jsonPath("$.data.startedAt").value(at.toString()))
            .andDo(
                document(
                    identifier = "setDemoMeetingDate_Success",
                    resourceDetails = resource("DemoMeetingDateResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 TSID", note)),
                        requestFields(
                            fieldWithPath("userId").description("허용 공간의 관리자 TSID")
                                .docsField(JsonFieldType.STRING, example = user, minLength = 13, maxLength = 13),
                            fieldWithPath("workspaceId").description("설정으로 허용한 데모 공간 TSID")
                                .docsField(JsonFieldType.STRING, example = workspace, minLength = 13, maxLength = 13),
                            fieldWithPath("startedAt").description("과거 업무 시작 시각, 마이크로초로 저장")
                                .docsField(JsonFieldType.STRING, example = at.toString(), format = "date-time"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.noteId").description("노트 TSID")
                                    .docsField(JsonFieldType.STRING, example = note),
                                fieldWithPath("data.startedAt").description("저장한 업무 시작 시각")
                                    .docsField(JsonFieldType.STRING, example = at.toString(), format = "date-time"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { setDate(user, workspace, note, at) }
    }

    @Test
    fun `녹음 뒤 날짜 변경과 허용하지 않은 공간을 구분해 거절한다`() {
        every { setDate(any(), any(), any(), any()) } throws DemoMeetingDateConflictException()
        perform(body).error(409, "DEMO_MEETING_DATE_CONFLICT", "setDemoMeetingDate_Started")
        every { setDate(any(), any(), any(), any()) } throws WorkspaceNotFoundException()
        perform(body).error(404, "WORKSPACE_NOT_FOUND", "setDemoMeetingDate_WorkspaceNotFound")
        every { setDate(any(), any(), any(), any()) } throws DemoMeetingDateInvalidException()
        perform(body).error(400, "BAD_REQUEST", "setDemoMeetingDate_Invalid")
    }

    @Test
    fun `DB 범위를 넘는 시각과 내부 토큰 없는 요청을 거절한다`() {
        perform(body.replace(at.toString(), "+10000-01-01T00:00:00Z"))
            .andExpect(status().isBadRequest)
        mockMvc.perform(put(path, note).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized)
    }

    private fun perform(value: String): ResultActions = mockMvc.perform(
        put(path, note).header("X-Internal-Token", "test-internal-token")
            .contentType(MediaType.APPLICATION_JSON).content(value),
    )

    private fun ResultActions.error(code: Int, name: String, identifier: String) {
        andExpect(status().`is`(code)).andExpect(jsonPath("$.error.code").value(name))
            .andDo(
                document(
                    identifier = identifier,
                    resourceDetails = resource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("noteId", "노트 TSID", note)),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun resource(response: String) = resourceDetails().tag("Notes")
        .summary("시작 전 데모 회의 업무 날짜 지정")
        .description("내부 토큰과 공간 allowlist 및 관리자 권한이 필요합니다. 기본 허용 공간은 없습니다. 실제 녹음 시각은 보존하며 시작 이후에는 거절합니다.")
        .requestSchema(Schema("DemoMeetingDateRequest")).responseSchema(Schema(response))
}
