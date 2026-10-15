package com.heymoa.note.presentation.api

import com.heymoa.note.application.NoteShareMailRepository
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.dto.SendNoteShareMailCommand
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.note.domain.NoteShareMail
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.note.infra.persistence.NoteShareMailJpaRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.InMemoryNoteShareMailPdfStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/** 진입부터 DB 까지 — 오류 코드별 거절이 아무것도 남기지 않는지, 접수가 메일·수신자·outbox·PDF 를 함께 남기는지. */
class NoteShareMailControllerApiTest(
    private val fixtures: Fixtures,
    private val sendNoteShareMail: SendNoteShareMailService,
    private val mails: NoteShareMailJpaRepository,
    private val noteShareMailRepository: NoteShareMailRepository,
    private val pdfStore: InMemoryNoteShareMailPdfStore,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractApiTest() {
    @BeforeEach
    fun clearStore() = pdfStore.objects.clear()

    @Test
    fun `PDF 를 받아 202 로 접수하고 같은 주소는 대소문자를 가리지 않고 합친다`() {
        val f = fixtures.memberWithNote()

        val mailId = send(f, recipients = listOf("Partner@Example.com", "partner@example.com", "guest@example.org"))
            .statusCode(202)
            .extract().path<String>("data.mailId")

        val mail = requireNotNull(noteShareMailRepository.findById(mailId))
        assertThat(mail.recipientCount).isEqualTo(2)
        assertThat(mail.includes).containsExactly(NoteShareMailInclude.TRANSCRIPT)
        assertThat(mail.noteTitle).isEqualTo(f.note.title)
        assertThat(mail.objectKey).startsWith(NoteShareMail.OBJECT_KEY_PREFIX)
        assertThat(mail.fileSha256).hasSize(64)
        assertThat(noteShareMailRepository.findRecipients(mailId).map { it.email })
            .containsExactly("Partner@Example.com", "guest@example.org")
        assertThat(pdfStore.objects[mail.objectKey]).isEqualTo(PDF)
        assertThat(outboxCount()).isEqualTo(1)
    }

    @Test
    fun `PDF 가 아니면 SHARE_MAIL_NOT_PDF 다`() {
        rejected(send(fixtures.memberWithNote(), file = "<html></html>".toByteArray()), 400, "SHARE_MAIL_NOT_PDF")
    }

    @Test
    fun `10MB 를 넘는 파일은 SHARE_MAIL_FILE_TOO_LARGE 다`() {
        val file = PDF + ByteArray(NoteShareMail.MAX_FILE_BYTES - PDF.size + 1)

        rejected(send(fixtures.memberWithNote(), file = file), 400, "SHARE_MAIL_FILE_TOO_LARGE")
    }

    @Test
    fun `받는 사람이 11명이면 SHARE_MAIL_TOO_MANY_RECIPIENTS 다`() {
        val recipients = List(NoteShareMail.MAX_RECIPIENTS + 1) { "r$it@example.com" }

        rejected(send(fixtures.memberWithNote(), recipients = recipients), 400, "SHARE_MAIL_TOO_MANY_RECIPIENTS")
    }

    @Test
    fun `중복을 합쳐 10명이면 받는다`() {
        val recipients = List(NoteShareMail.MAX_RECIPIENTS) { "r$it@example.com" } + "R0@example.com"

        send(fixtures.memberWithNote(), recipients = recipients).statusCode(202)
    }

    @Test
    fun `형식이 틀린 주소가 하나라도 있으면 SHARE_MAIL_INVALID_RECIPIENT 다`() {
        val f = fixtures.memberWithNote()

        rejected(send(f, recipients = listOf("ok@example.com", "not-an-email")), 400, "SHARE_MAIL_INVALID_RECIPIENT")
        rejected(send(f, recipients = listOf("a@example.com\r\nBcc: x@evil.test")), 400, "SHARE_MAIL_INVALID_RECIPIENT")
    }

    @Test
    fun `메시지가 상한을 넘으면 SHARE_MAIL_MESSAGE_TOO_LONG 다`() {
        val message = "a".repeat(NoteShareMail.MAX_MESSAGE_LENGTH + 1)

        rejected(send(fixtures.memberWithNote(), message = message), 400, "SHARE_MAIL_MESSAGE_TOO_LONG")
    }

    @Test
    fun `한 시간 칸에 상한을 넘긴 발송은 SHARE_MAIL_RATE_LIMITED 다`() {
        val f = fixtures.memberWithNote()
        repeat(NoteShareMail.MAX_SENDS_PER_WINDOW) {
            sendNoteShareMail(
                SendNoteShareMailCommand(f.userId, f.noteId, PDF, listOf("a@example.com"), null, emptySet()),
            )
        }

        send(f).statusCode(429).body("error.code", equalTo("SHARE_MAIL_RATE_LIMITED"))

        assertThat(mails.count()).isEqualTo(NoteShareMail.MAX_SENDS_PER_WINDOW.toLong())
    }

    @Test
    fun `노트의 워크스페이스 멤버가 아니면 404 이고 아무것도 남기지 않는다`() {
        val f = fixtures.memberWithNote()
        val outsider = fixtures.user("외부인")

        rejected(send(f, user = outsider), 404, "WORKSPACE_NOT_FOUND")
    }

    @Test
    fun `보낸 사람은 받는 사람별 발송 결과를 입력 순서로 본다`() {
        val f = fixtures.memberWithNote()
        val mailId = send(f, recipients = listOf("partner@example.com", "guest@example.org"))
            .extract().path<String>("data.mailId")

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/{noteId}/share-mails/{mailId}", f.noteId, mailId)
            .then().statusCode(200)
            .body("data.mailId", equalTo(mailId))
            .body("data.recipients.email", contains("partner@example.com", "guest@example.org"))
            .body("data.completed", equalTo(false))
            .body("data.recipients.outcome", contains("IN_PROGRESS", "IN_PROGRESS"))
            .body("data.recipients.status", contains("PENDING", "PENDING"))
    }

    @Test
    fun `노트별 목록은 내가 보낸 메일만 최근 것부터 담는다`() {
        val f = fixtures.memberWithNote()
        val first = send(f).extract().path<String>("data.mailId")
        val second = send(f).extract().path<String>("data.mailId")
        val colleague = fixtures.addMember(f.workspace)
        send(f, user = colleague)

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/{noteId}/share-mails", f.noteId)
            .then().statusCode(200)
            .body("data.mails.mailId", contains(second, first))
            .body("data.mails[0].recipients.email", contains("partner@example.com"))
    }

    @Test
    fun `같은 노트의 다른 멤버가 보낸 메일은 SHARE_MAIL_NOT_FOUND 다`() {
        val f = fixtures.memberWithNote()
        val mailId = send(f).extract().path<String>("data.mailId")
        val colleague = fixtures.addMember(f.workspace)

        given().cookie(cookieName(), accessToken(colleague))
            .get("/v1/notes/{noteId}/share-mails/{mailId}", f.noteId, mailId)
            .then().statusCode(404)
            .body("error.code", equalTo("SHARE_MAIL_NOT_FOUND"))
    }

    @Test
    fun `다른 노트 경로로 부르면 SHARE_MAIL_NOT_FOUND 다`() {
        val f = fixtures.memberWithNote()
        val mailId = send(f).extract().path<String>("data.mailId")
        val otherNote = requireNotNull(fixtures.note(f.project).id)

        given().cookie(cookieName(), accessToken(f.user))
            .get("/v1/notes/{noteId}/share-mails/{mailId}", otherNote, mailId)
            .then().statusCode(404)
            .body("error.code", equalTo("SHARE_MAIL_NOT_FOUND"))
    }

    private fun rejected(response: ValidatableResponse, status: Int, code: String) {
        response.statusCode(status).body("error.code", equalTo(code))
        assertThat(mails.count()).isZero()
        assertThat(pdfStore.objects).isEmpty()
        assertThat(outboxCount()).isZero()
    }

    private fun send(
        f: MemberWithNote,
        user: User = f.user,
        file: ByteArray = PDF,
        recipients: List<String> = listOf("partner@example.com"),
        message: String? = "see attached",
    ): ValidatableResponse {
        val request = given().cookie(cookieName(), accessToken(user))
            .contentType("multipart/form-data")
            .multiPart("file", "client-name.txt", file, "text/plain")
            .multiPart("include", NoteShareMailInclude.TRANSCRIPT.name)
        recipients.forEach { request.multiPart("recipients", it) }
        message?.let { request.multiPart("message", it) }
        return request.post("/v1/notes/{noteId}/share-mails", f.noteId).then()
    }

    private fun outboxCount() = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM outbox_events WHERE event_type = ?",
        Int::class.java,
        NoteOutboxEvent.NOTE_SHARE_MAIL_REQUESTED.name,
    )

    private companion object {
        val PDF = "%PDF-1.7\n%âã\n".toByteArray()
    }
}
