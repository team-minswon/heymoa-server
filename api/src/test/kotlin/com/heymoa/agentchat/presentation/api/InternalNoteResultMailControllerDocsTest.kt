package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.note.application.SendNoteResultMailService
import com.heymoa.note.application.dto.NoteResultMailAudience
import com.heymoa.note.application.dto.NoteResultMailResult
import com.heymoa.note.application.dto.SendNoteResultMailCommand
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.note.application.exception.NoteResultMailRateLimitedException
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.agentWriteFields
import com.heymoa.support.docs.agentWriteQueryParameters
import com.heymoa.support.docs.agentWriteResource
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalNoteResultMailControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var sendNoteResultMail: SendNoteResultMailService

    private val note = DocsFixtures.NOTE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val recipient = DocsFixtures.OTHER_MEMBER_ID
    private val mailId = DocsFixtures.OTHER_KNOWLEDGE_ITEM_ID
    private val subject = "주간 회의 결과"
    private val body = "결정 사항을 공유합니다."
    private val description =
        "회의 결과 메일의 발송을 요청한다. 받는 사람은 이메일 주소가 아니라 userId 로만 지정한다. `audience` 가 " +
            "`NOTE_PARTICIPANTS` 이면 실행 시점의 노트 참석자 중 워크스페이스 멤버 전원이 받는 사람이고 `expectedUserIds` 와 " +
            "다르면 거절한다. `USERS` 이면 `userIds` 가 전부 워크스페이스 멤버여야 하고 하나라도 아니면 전부 거절한다. " +
            "발송은 큐를 거치므로 202 로 접수(`QUEUED`)만 알린다. 요청자당 하루 30회를 넘기면 429 다."

    @Test
    fun `에이전트가 멤버를 지정해 회의 결과 메일의 발송을 요청한다`() {
        every {
            sendNoteResultMail(
                SendNoteResultMailCommand(user, note, NoteResultMailAudience.Users(listOf(recipient)), subject, body),
            )
        } returns NoteResultMailResult(mailId, listOf(recipient))

        performWrite(requestBody())
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.data.status").value("QUEUED"))
            .andExpect(jsonPath("$.data.target.kind").value("RESULT_MAIL"))
            .andDo(
                document(
                    identifier = "sendAgentNoteResultMail_Success",
                    resourceDetails = resource("AgentWriteNoteResultMailResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        agentWriteQueryParameters(),
                        requestFields(
                            fieldWithPath("audience").description("받는 사람 지정 방식").docsField(JsonFieldType.OBJECT),
                            fieldWithPath(
                                "audience.type",
                            ).description("`USERS`(지정한 멤버) 또는 `NOTE_PARTICIPANTS`(회의 참석 멤버 전원)")
                                .docsField(
                                    JsonFieldType.STRING,
                                    example = "USERS",
                                    enumValues = listOf("NOTE_PARTICIPANTS", "USERS"),
                                ),
                            fieldWithPath(
                                "audience.userIds",
                            ).description("`USERS` 일 때 받는 멤버의 userId. 전부 워크스페이스 멤버여야 한다")
                                .docsField(
                                    JsonFieldType.ARRAY,
                                    optional = true,
                                    maxItems = 200,
                                    itemType = "string",
                                    itemExample = recipient,
                                ),
                            fieldWithPath("audience.expectedUserIds")
                                .description("`NOTE_PARTICIPANTS` 일 때 승인 카드에 보인 명단. 실행 시점의 참석 멤버와 다르면 거절한다")
                                .docsField(
                                    JsonFieldType.ARRAY,
                                    optional = true,
                                    maxItems = 200,
                                    itemType = "string",
                                    itemExample = recipient,
                                ),
                            fieldWithPath("subject").description("메일 제목. 한 줄로 접는다")
                                .docsField(JsonFieldType.STRING, example = subject, minLength = 1, maxLength = 200),
                            fieldWithPath("body").description("메일 본문(평문). 서버가 고정 틀(노트 링크, 회신 주소)에 넣는다")
                                .docsField(JsonFieldType.STRING, example = body, minLength = 1, maxLength = 10_000),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.data.mailId", "접수한 메일의 13자리 TSID", mailId),
                                fieldWithPath("data.data.status").description("접수 상태. 발송을 요청했을 뿐 아직 보낸 것이 아니다")
                                    .docsField(JsonFieldType.STRING, example = "QUEUED", enumValues = listOf("QUEUED")),
                                fieldWithPath("data.data.recipientUserIds").description("받는 사람의 userId. 주소는 내보내지 않는다")
                                    .docsField(
                                        JsonFieldType.ARRAY,
                                        itemType = "string",
                                        itemExample = recipient,
                                    ),
                                *agentWriteFields(AgentWriteTargetKind.RESULT_MAIL, mailId).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 멤버가 아닌 사람에게 보내려 하면 거절한다`() {
        every { sendNoteResultMail(any()) } throws NotWorkspaceMemberException()

        performWrite(requestBody())
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("NOT_WORKSPACE_MEMBER"))
            .andDo(errorDocument("sendAgentNoteResultMail_NotWorkspaceMemberException"))
    }

    @Test
    fun `에이전트가 보인 명단과 지금 참석자가 다르면 거절한다`() {
        every { sendNoteResultMail(any()) } throws NoteParticipantsConflictException()

        performWrite(requestBody())
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("NOTE_PARTICIPANTS_CONFLICT"))
            .andDo(errorDocument("sendAgentNoteResultMail_NoteParticipantsConflictException"))
    }

    @Test
    fun `에이전트가 하루 발송 한도를 넘기면 429 다`() {
        every { sendNoteResultMail(any()) } throws NoteResultMailRateLimitedException()

        performWrite(requestBody())
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.error.code").value("NOTE_RESULT_MAIL_RATE_LIMITED"))
            .andDo(errorDocument("sendAgentNoteResultMail_NoteResultMailRateLimitedException"))
    }

    @Test
    fun `받는 사람이 비었거나 종류를 모르면 서비스를 부르지 않고 잘못된 요청이다`() {
        performWrite("""{"audience":{"type":"USERS","userIds":[]},"subject":"$subject","body":"$body"}""")
            .andExpect(status().isBadRequest)
        performWrite("""{"audience":{"type":"EMAIL","to":"a@b.c"},"subject":"$subject","body":"$body"}""")
            .andExpect(status().isBadRequest)

        verify(exactly = 0) { sendNoteResultMail(any()) }
    }

    private fun requestBody() =
        """{"audience":{"type":"USERS","userIds":["$recipient"]},"subject":"$subject","body":"$body"}"""

    private fun performWrite(body: String): ResultActions = mockMvc.perform(
        post("/internal/v1/notes/{noteId}/result-mails", note)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .queryParam("approvalId", DocsFixtures.AGENT_APPROVAL_ID)
            .queryParam("requestedBy", user)
            .accept(MediaType.APPLICATION_JSON)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun resource(responseSchema: String): ResourceSnippetDetails =
        agentWriteResource("에이전트용 회의 결과 메일 발송", description, responseSchema, "SendNoteResultMailRequest")

    private fun errorDocument(identifier: String) = document(
        identifier = identifier,
        resourceDetails = resource("AppErrorResponse"),
        snippets = arrayOf(
            pathParameters(noteParameter()),
            agentWriteQueryParameters(),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun noteParameter() = tsidParameter("noteId", "노트의 13자리 TSID", note)
}
