package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.application.exception.NoteShareMailFileTooLargeException
import com.heymoa.note.application.exception.NoteShareMailInvalidRecipientException
import com.heymoa.note.application.exception.NoteShareMailMessageTooLongException
import com.heymoa.note.application.exception.NoteShareMailNotPdfException
import com.heymoa.note.application.exception.NoteShareMailQuotaExceededException
import com.heymoa.note.application.exception.NoteShareMailRateLimitedException
import com.heymoa.note.application.exception.NoteShareMailTooManyRecipientsException
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.shared.domain.BaseException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.multipart
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.ResultMatcher
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NoteShareMailControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var sendNoteShareMail: SendNoteShareMailService

    private val pdf = "%PDF-1.7\n".toByteArray()

    @Test
    @WithMockMember
    fun `회의록 PDF 를 첨부한 공유 메일을 접수한다`() {
        val command = slot<SendNoteShareMailCommand>()
        every { sendNoteShareMail(capture(command)) } returns MAIL_ID

        perform()
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.mailId").value(MAIL_ID))
            .andDo(
                document(
                    identifier = "sendNoteShareMail_Success",
                    resourceDetails = resource("NoteShareMailResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.mailId", "접수한 공유 메일의 13자리 TSID", MAIL_ID),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        assertThat(command.captured.userId).isEqualTo(DocsFixtures.MEMBER_ID)
        assertThat(command.captured.noteId).isEqualTo(DocsFixtures.NOTE_ID)
        assertThat(command.captured.file).isEqualTo(pdf)
        assertThat(command.captured.recipients).containsExactly(RECIPIENT, OTHER_RECIPIENT)
        assertThat(command.captured.message).isEqualTo(MESSAGE)
        assertThat(command.captured.includes).containsExactlyInAnyOrder(*NoteShareMailInclude.entries.toTypedArray())
    }

    @Test
    @WithMockMember
    fun `PDF 가 아니면 거절한다`() = rejects(NoteShareMailNotPdfException(), status().isBadRequest, "SHARE_MAIL_NOT_PDF")

    @Test
    @WithMockMember
    fun `파일이 크면 거절한다`() =
        rejects(NoteShareMailFileTooLargeException(), status().isBadRequest, "SHARE_MAIL_FILE_TOO_LARGE")

    @Test
    @WithMockMember
    fun `받는 사람이 많으면 거절한다`() =
        rejects(NoteShareMailTooManyRecipientsException(), status().isBadRequest, "SHARE_MAIL_TOO_MANY_RECIPIENTS")

    @Test
    @WithMockMember
    fun `주소 형식이 틀리면 거절한다`() =
        rejects(NoteShareMailInvalidRecipientException(), status().isBadRequest, "SHARE_MAIL_INVALID_RECIPIENT")

    @Test
    @WithMockMember
    fun `메시지가 길면 거절한다`() =
        rejects(NoteShareMailMessageTooLongException(), status().isBadRequest, "SHARE_MAIL_MESSAGE_TOO_LONG")

    @Test
    @WithMockMember
    fun `보낸 사람의 시간당 횟수를 넘기면 429 다`() =
        rejects(NoteShareMailRateLimitedException(), status().isTooManyRequests, "SHARE_MAIL_RATE_LIMITED")

    @Test
    @WithMockMember
    fun `회의록 하나의 받는 사람 누계를 넘기면 409 다`() =
        rejects(NoteShareMailQuotaExceededException(), status().isConflict, "SHARE_MAIL_NOTE_QUOTA_EXCEEDED")

    @Test
    @WithMockMember
    fun `노트가 없으면 404 다`() = rejects(NoteNotFoundException(), status().isNotFound, "NOTE_NOT_FOUND")

    @Test
    @WithMockMember
    fun `노트의 워크스페이스 멤버가 아니면 404 다`() = rejects(WorkspaceNotFoundException(), status().isNotFound, "WORKSPACE_NOT_FOUND")

    @Test
    @WithMockMember
    fun `모르는 붙임 종류면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(request().param("include", "SUMMARY"))
            .andExpect(status().isBadRequest)

        verify(exactly = 0) { sendNoteShareMail(any()) }
    }

    private fun rejects(exception: BaseException, expected: ResultMatcher, code: String) {
        every { sendNoteShareMail(any()) } throws exception

        perform()
            .andExpect(expected)
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = "sendNoteShareMail_${exception.javaClass.simpleName}",
                    resourceDetails = resource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun request() = multipart("/v1/notes/{noteId}/share-mails", DocsFixtures.NOTE_ID)
        .file(MockMultipartFile("file", "client-name.pdf", MediaType.APPLICATION_PDF_VALUE, pdf))
        .param("recipients", RECIPIENT, OTHER_RECIPIENT)
        .param("message", MESSAGE)
        .accept(MediaType.APPLICATION_JSON)

    private fun perform(): ResultActions = mockMvc.perform(
        request().param("include", *NoteShareMailInclude.entries.map { it.name }.toTypedArray()),
    )

    /** multipart 본문은 생성기가 못 옮겨 `NoteShareMailMultipartSchema` 가 심습니다. 여기 requestSchema 를 줘도 쓰이지 않습니다. */
    private fun resource(responseSchema: String): ResourceSnippetDetails = resourceDetails()
        .tag("Notes")
        .summary("회의록 메일 공유")
        .description(DESCRIPTION)
        .responseSchema(Schema(responseSchema))

    private fun noteParameter() = tsidParameter("noteId", "노트의 13자리 TSID", DocsFixtures.NOTE_ID)

    private companion object {
        const val MAIL_ID = "0K9GVJT2C4Q22"
        const val RECIPIENT = "partner@example.com"
        const val OTHER_RECIPIENT = "guest@example.org"
        const val MESSAGE = "지난 회의록 공유드립니다."
        val DESCRIPTION =
            "web 이 만든 회의록 PDF 를 받아 검증한 뒤 받는 사람마다 첨부 메일을 보낸다. `multipart/form-data` 이고 부분은 " +
                "`file`(PDF), `recipients`(주소, 여러 번 반복), `message`(선택), `include`(선택, 여러 번 반복)다. " +
                "워크스페이스 밖 주소도 되고 같은 주소는 대소문자를 가리지 않고 합친다. 파일은 앞부분이 `%PDF-` 여야 하고, " +
                "첨부 파일 이름과 형식은 서버가 정한다(클라이언트 파일 이름은 쓰지 않는다). 발송은 큐를 거치므로 202 는 접수일 뿐 " +
                "수신 성공을 보장하지 않는다. 그 노트를 열람할 수 있는 워크스페이스 멤버만 부를 수 있다. 파일이 multipart 상한을 " +
                "넘으면 서비스에 닿기 전에 413 `PAYLOAD_TOO_LARGE` 다."
    }
}
