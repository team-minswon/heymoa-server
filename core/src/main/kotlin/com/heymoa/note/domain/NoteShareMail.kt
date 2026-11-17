package com.heymoa.note.domain

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.singleLine
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter

class NoteShareMail private constructor(
    val id: String?,
    val noteId: String,
    val workspaceId: String,
    val requestedBy: String,
    val noteTitle: String,
    val meetingAt: Instant,
    val objectKey: String,
    val fileSha256: String,
    val recipientCount: Int,
    val includes: Set<NoteShareMailInclude>,
    val message: String?,
    val createdAt: Instant?,
) {
    init {
        require(recipientCount in 1..MAX_RECIPIENTS) { "받는 사람 수가 범위를 벗어났습니다: $recipientCount" }
        require(message == null || message.length <= MAX_MESSAGE_LENGTH) { "메시지가 깁니다." }
    }

    val subject: String get() = subject(Language.KO)

    fun subject(language: Language): String = if (language ==
        Language.EN
    ) {
        "[Meeting notes] $noteTitle"
    } else {
        "[회의록] $noteTitle"
    }

    val attachmentFileName: String get() = attachmentFileName(Language.KO)

    fun attachmentFileName(language: Language): String {
        val title = singleLine(noteTitle).replace(UNSAFE_FILE_NAME_CHARS, "_").take(MAX_FILE_NAME_TITLE_LENGTH)
        val prefix = if (language == Language.EN) "Meeting_notes" else "회의록"
        return "${prefix}_${title}_${FILE_DATE.format(meetingAt.atZone(SERVICE_ZONE))}.pdf"
    }

    companion object {
        const val MAX_RECIPIENTS = 10

        /** multipart 상한(`application.yml`)이 이보다 넉넉해야 이 값으로 거절됩니다. */
        const val MAX_FILE_BYTES = 10 * 1024 * 1024

        const val MAX_SENDS_PER_WINDOW = 30
        val SEND_WINDOW: Duration = Duration.ofHours(1)

        const val MAX_MESSAGE_LENGTH = 1_000

        /** RFC 5321 의 주소 길이 상한입니다. */
        const val MAX_EMAIL_LENGTH = 254

        const val OBJECT_KEY_PREFIX = "share-mails/"

        const val PDF_CONTENT_TYPE = "application/pdf"

        private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)

        private val EMAIL = Regex(
            """^[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*""" +
                """@([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,63}$""",
        )
        private val UNSAFE_FILE_NAME_CHARS = Regex("""[\\/:*?"<>|]""")
        private const val MAX_FILE_NAME_TITLE_LENGTH = 50
        private val FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")

        fun isPdf(content: ByteArray): Boolean =
            content.size >= PDF_MAGIC.size && PDF_MAGIC.indices.all { content[it] == PDF_MAGIC[it] }

        fun isValidEmail(email: String): Boolean = email.length <= MAX_EMAIL_LENGTH && EMAIL.matches(email)

        fun distinctRecipients(emails: List<String>): List<String> =
            emails.map { it.trim() }.distinctBy { it.lowercase() }

        fun create(
            noteId: String,
            workspaceId: String,
            requestedBy: String,
            noteTitle: String,
            meetingAt: Instant,
            objectKey: String,
            fileSha256: String,
            recipientCount: Int,
            includes: Set<NoteShareMailInclude>,
            message: String?,
        ) = NoteShareMail(
            null, noteId, workspaceId, requestedBy, noteTitle, meetingAt, objectKey, fileSha256, recipientCount,
            includes, message, null,
        )

        fun restore(
            id: String,
            noteId: String,
            workspaceId: String,
            requestedBy: String,
            noteTitle: String,
            meetingAt: Instant,
            objectKey: String,
            fileSha256: String,
            recipientCount: Int,
            includes: Set<NoteShareMailInclude>,
            message: String?,
            createdAt: Instant,
        ) = NoteShareMail(
            id, noteId, workspaceId, requestedBy, noteTitle, meetingAt, objectKey, fileSha256, recipientCount,
            includes, message, createdAt,
        )
    }
}
