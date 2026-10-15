package com.heymoa.note.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.note.application.GetNoteShareMailService
import com.heymoa.note.application.ListNoteShareMailsService
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.dto.NoteShareMailResult
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.application.exception.NoteShareMailFileTooLargeException
import com.heymoa.note.application.exception.NoteShareMailInvalidRecipientException
import com.heymoa.note.application.exception.NoteShareMailMessageTooLongException
import com.heymoa.note.application.exception.NoteShareMailNotFoundException
import com.heymoa.note.application.exception.NoteShareMailNotPdfException
import com.heymoa.note.application.exception.NoteShareMailRateLimitedException
import com.heymoa.note.application.exception.NoteShareMailTooManyRecipientsException
import com.heymoa.note.domain.NoteShareMailFailure
import com.heymoa.note.domain.NoteShareMailFailureCode
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.note.domain.NoteShareMailOutcome
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import com.heymoa.shared.domain.BaseException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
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
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.multipart
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.ResultMatcher
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NoteShareMailControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var sendNoteShareMail: SendNoteShareMailService

    @Autowired private lateinit var getNoteShareMail: GetNoteShareMailService

    @Autowired private lateinit var listNoteShareMails: ListNoteShareMailsService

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

    @Test
    @WithMockMember
    fun `보낸 공유 메일의 받는 사람별 발송 결과를 조회한다`() {
        every { getNoteShareMail(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID, MAIL_ID) } returns sampleResult()

        mockMvc.perform(statusRequest())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.completed").value(false))
            .andExpect(jsonPath("$.data.recipients[0].outcome").value("DELIVERED"))
            .andExpect(jsonPath("$.data.recipients[1].failure.code").value("MAILBOX_FULL"))
            .andExpect(jsonPath("$.data.recipients[1].failure.retryable").value(true))
            .andExpect(jsonPath("$.data.recipients[2].failure").doesNotExist())
            .andDo(
                document(
                    identifier = "getNoteShareMail_Success",
                    resourceDetails = statusResource("NoteShareMailStatusResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), mailParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*mailFields("data.")).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `한 노트에서 내가 보낸 공유 메일을 최근 것부터 조회한다`() {
        every { listNoteShareMails(DocsFixtures.MEMBER_ID, DocsFixtures.NOTE_ID) } returns listOf(sampleResult())

        mockMvc.perform(get("/v1/notes/{noteId}/share-mails", DocsFixtures.NOTE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.mails[0].mailId").value(MAIL_ID))
            .andDo(
                document(
                    identifier = "listNoteShareMails_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notes")
                        .summary("내가 보낸 회의록 공유 메일 목록")
                        .description(
                            "한 노트에서 내가 보낸 공유 메일과 받는 사람별 발송 결과를 최근 것부터 " +
                                "${ListNoteShareMailsService.LIMIT}통까지 돌려준다. 다른 사람이 보낸 메일은 담지 않는다. " +
                                "보내기 창을 닫아 mailId 를 잃었을 때 결과를 다시 찾는 자리다.",
                        )
                        .responseSchema(Schema("NoteShareMailListResponse")),
                    snippets = arrayOf(
                        pathParameters(noteParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.mails").description("보낸 메일. 최근 것부터").docsField(JsonFieldType.ARRAY),
                                *mailFields("data.mails[]."),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    /** 받는 사람 셋 — 전달됨, 받은편지함이 가득 차 실패, 아직 진행 중. */
    private fun sampleResult() = NoteShareMailResult(
        mailId = MAIL_ID,
        requestedAt = DocsFixtures.OCCURRED_AT,
        recipients = listOf(
            NoteShareMailResult.Recipient(
                RECIPIENT,
                NoteShareMailRecipientStatus.DELIVERED,
                null,
                DocsFixtures.OCCURRED_AT,
            ),
            NoteShareMailResult.Recipient(
                OTHER_RECIPIENT,
                NoteShareMailRecipientStatus.SOFT_BOUNCED,
                NoteShareMailFailure(NoteShareMailFailureCode.MAILBOX_FULL, retryable = true),
                DocsFixtures.OCCURRED_AT,
            ),
            NoteShareMailResult.Recipient(THIRD_RECIPIENT, NoteShareMailRecipientStatus.PENDING, null, null),
        ),
    )

    private fun mailFields(prefix: String) = arrayOf(
        tsidField("${prefix}mailId", "공유 메일의 13자리 TSID", MAIL_ID),
        instantField("${prefix}requestedAt", "접수 시각"),
        fieldWithPath("${prefix}completed").description(
            "모든 받는 사람의 결과가 정해져 더 바뀔 것이 없으면 true. 화면은 이 값을 보고 다시 묻기를 멈춘다",
        ).docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("${prefix}recipients").description("받는 사람마다 하나. 입력 순서(같은 주소를 합친 뒤)")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("${prefix}recipients[].email").description("받는 사람 주소")
            .docsField(JsonFieldType.STRING, example = RECIPIENT),
        fieldWithPath("${prefix}recipients[].outcome").description(OUTCOME_DESCRIPTION)
            .docsField(
                JsonFieldType.STRING,
                example = "DELIVERED",
                enumValues = NoteShareMailOutcome.entries.map { it.name },
            ),
        fieldWithPath("${prefix}recipients[].status").description(STATUS_DESCRIPTION)
            .docsField(
                JsonFieldType.STRING,
                example = "DELIVERED",
                enumValues = NoteShareMailRecipientStatus.entries.map { it.name },
            ),
        fieldWithPath("${prefix}recipients[].failure").description("outcome 이 FAILED 일 때만 있다. 그 밖에는 null")
            .optional()
            .docsField(JsonFieldType.OBJECT, nullable = true),
        fieldWithPath("${prefix}recipients[].failure.code").description(FAILURE_CODE_DESCRIPTION)
            .optional()
            .docsField(
                JsonFieldType.STRING,
                example = "MAILBOX_FULL",
                enumValues = NoteShareMailFailureCode.entries.map { it.name },
            ),
        fieldWithPath("${prefix}recipients[].failure.retryable").description(
            "같은 주소에 같은 파일로 다시 보내면 갈 수 있으면 true. MAILBOX_FULL·TEMPORARY 만 true 다",
        ).optional().docsField(JsonFieldType.BOOLEAN),
        instantField(
            "${prefix}recipients[].statusChangedAt",
            "상태가 마지막으로 바뀐 시각. 아직 대기 중이면 null",
            nullable = true,
        ).optional(),
    )

    @Test
    @WithMockMember
    fun `내가 보낸 메일이 아니거나 없으면 404 다`() {
        every { getNoteShareMail(any(), any(), any()) } throws NoteShareMailNotFoundException()

        mockMvc.perform(statusRequest())
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("SHARE_MAIL_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getNoteShareMail_NoteShareMailNotFoundException",
                    resourceDetails = statusResource("AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(noteParameter(), mailParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun statusRequest() = get("/v1/notes/{noteId}/share-mails/{mailId}", DocsFixtures.NOTE_ID, MAIL_ID)
        .accept(MediaType.APPLICATION_JSON)

    private fun statusResource(responseSchema: String): ResourceSnippetDetails = resourceDetails()
        .tag("Notes")
        .summary("회의록 공유 메일 발송 상태 조회")
        .description(
            "보낸 공유 메일의 받는 사람별 발송 결과를 돌려준다. 보낸 사람 본인만 볼 수 있고, 다른 사람이 보낸 메일은 없는 " +
                "메일과 같게 404 `SHARE_MAIL_NOT_FOUND` 다. 결과는 SES 이벤트가 오면 바뀌므로 화면은 `completed` 가 true 가 " +
                "될 때까지 다시 불러 본다.",
        )
        .responseSchema(Schema(responseSchema))

    private fun mailParameter() = tsidParameter("mailId", "공유 메일의 13자리 TSID", MAIL_ID)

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
        const val THIRD_RECIPIENT = "third@example.net"
        const val OUTCOME_DESCRIPTION =
            "화면이 묶어 그리는 결과. IN_PROGRESS 아직 진행 중(PENDING·ACCEPTED·DELAYED) · DELIVERED 받는 서버에 도착함" +
                "(스팸 신고된 COMPLAINED 도 도착한 것이라 여기다) · FAILED 전달 실패(SOFT_BOUNCED·BOUNCED·FAILED)"
        const val FAILURE_CODE_DESCRIPTION =
            "실패 이유. 문구는 화면이 정한다. INVALID_ADDRESS 주소 형식 · ADDRESS_NOT_FOUND 없는 주소 · SUPPRESSED 전에 반송·신고돼 " +
                "차단된 주소 · MAILBOX_FULL 받은편지함이 가득 참 · MESSAGE_TOO_LARGE 받는 서버가 크기를 거부 · " +
                "CONTENT_REJECTED 내용·첨부 거부 · TEMPORARY 일시 장애로 SES 가 포기 · UNKNOWN 알 수 없음"
        const val MESSAGE = "지난 회의록 공유드립니다."
        const val STATUS_DESCRIPTION =
            "발송 상태. PENDING 아직 SES 에 넘기지 못함(다시 시도 중) · ACCEPTED SES 가 받음(전달 확인 전) · DELAYED 받는 서버가 " +
                "잠시 거절해 SES 가 다시 보내는 중 · DELIVERED 받는 메일 서버가 받음(열람은 뜻하지 않음) · SOFT_BOUNCED 일시적 " +
                "문제로 전달 실패(나중에 다시 보내면 갈 수 있음) · BOUNCED 주소가 없거나 받기를 거절함 · FAILED SES 가 접수 단계에서 " +
                "거절함 · COMPLAINED 받는 사람이 스팸으로 신고함"
        val DESCRIPTION =
            "web 이 만든 회의록 PDF 를 받아 검증한 뒤 받는 사람마다 첨부 메일을 보낸다. `multipart/form-data` 이고 부분은 " +
                "`file`(PDF), `recipients`(주소, 여러 번 반복), `message`(선택), `include`(선택, 여러 번 반복)다. " +
                "워크스페이스 밖 주소도 되고 같은 주소는 대소문자를 가리지 않고 합친다. 파일은 앞부분이 `%PDF-` 여야 하고, " +
                "첨부 파일 이름과 형식은 서버가 정한다(클라이언트 파일 이름은 쓰지 않는다). 발송은 큐를 거치므로 202 는 접수일 뿐 " +
                "수신 성공을 보장하지 않는다. 받는 사람별 결과는 `GET /v1/notes/{noteId}/share-mails/{mailId}` 로 본다. " +
                "그 노트를 열람할 수 있는 워크스페이스 멤버만 부를 수 있다. 파일이 multipart 상한을 " +
                "넘으면 서비스에 닿기 전에 413 `PAYLOAD_TOO_LARGE` 다."
    }
}
