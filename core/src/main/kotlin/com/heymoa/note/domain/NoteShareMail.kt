package com.heymoa.note.domain

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.singleLine
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter

/**
 * 사용자가 web 에서 만든 회의록 PDF 를 첨부해 직접 고른 주소(워크스페이스 밖 포함)로 보내는 메일입니다. 받는 사람은
 * [NoteShareMailRecipient] 가 가지고, PDF 는 저장소의 [objectKey] 에 있습니다(30일 뒤 수명 주기가 지웁니다. 이 행은 남습니다).
 *
 * 회의명과 일시는 접수 때 값을 그대로 남깁니다 — 보내는 동안 노트 제목이 바뀌거나 노트가 지워져도 사용자가 보낸 그 메일이 나갑니다.
 *
 * 제한값은 이 companion 이 소유합니다. 사용자가 올린 파일을 우리 도메인으로 보내는 통로가 되지 않게 수신자·크기·빈도를 함께 막습니다.
 *
 * JPA 를 모르는 도메인 모델입니다. 매핑은 영속 모듈의 `NoteShareMailEntity` 가 하고, 추가만 합니다. [id] 는 저장 전에는 비어 있습니다.
 */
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
    /** 접수 시각입니다. 저장 전에는 비어 있습니다. */
    val createdAt: Instant?,
) {
    init {
        require(recipientCount in 1..MAX_RECIPIENTS) { "받는 사람 수가 범위를 벗어났습니다: $recipientCount" }
        require(message == null || message.length <= MAX_MESSAGE_LENGTH) { "메시지가 깁니다." }
    }

    /** 제목은 헤더로 나가므로 한 줄입니다. 회의명은 노트가 이미 한 줄로 접어 둔 값입니다. */
    val subject: String get() = subject(Language.KO)

    fun subject(language: Language): String = if (language ==
        Language.EN
    ) {
        "[Meeting notes] $noteTitle"
    } else {
        "[회의록] $noteTitle"
    }

    /** 클라이언트가 보낸 파일 이름을 쓰지 않고 서버가 짓습니다. 파일 시스템이 거부하는 글자는 밑줄로 바꿉니다. */
    val attachmentFileName: String get() = attachmentFileName(Language.KO)

    fun attachmentFileName(language: Language): String {
        val title = singleLine(noteTitle).replace(UNSAFE_FILE_NAME_CHARS, "_").take(MAX_FILE_NAME_TITLE_LENGTH)
        val prefix = if (language == Language.EN) "Meeting_notes" else "회의록"
        return "${prefix}_${title}_${FILE_DATE.format(meetingAt.atZone(SERVICE_ZONE))}.pdf"
    }

    companion object {
        /** 한 번에 받는 사람 상한입니다. 같은 주소를 합친 뒤에 셉니다. */
        const val MAX_RECIPIENTS = 10

        /** 첨부 PDF 크기 상한입니다. web(APP-1111) 실측 뒤 조정합니다. multipart 상한(`application.yml`)은 이보다 넉넉해야 이 값으로 거절됩니다. */
        const val MAX_FILE_BYTES = 10 * 1024 * 1024

        /** 보낸 사람 한 명이 [SEND_WINDOW] 칸 하나에 보낼 수 있는 횟수입니다. 실패한 시도도 셉니다. */
        const val MAX_SENDS_PER_WINDOW = 30
        val SEND_WINDOW: Duration = Duration.ofHours(1)

        /** 보낸 사람이 남기는 말의 상한입니다. 본문은 짧은 안내라 긴 글을 실을 자리가 아닙니다. */
        const val MAX_MESSAGE_LENGTH = 1_000

        /** RFC 5321 의 주소 길이 상한입니다. */
        const val MAX_EMAIL_LENGTH = 254

        /** PDF 를 두는 접두어입니다. 30일 만료 수명 주기 규칙이 이 접두어에 걸립니다(`deploy/app/README.md`). */
        const val OBJECT_KEY_PREFIX = "share-mails/"

        const val PDF_CONTENT_TYPE = "application/pdf"

        private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)

        /**
         * 형식만 봅니다. 도달 여부는 보내 봐야 압니다. 로컬 부분은 점으로 이은 atom(연속·앞뒤 점 금지), 도메인은 하이픈이
         * 앞뒤에 없는 라벨과 영문 최상위 도메인입니다. ASCII 만 받아 공백·제어문자가 헤더에 끼어들지 못하게 합니다.
         */
        private val EMAIL = Regex(
            """^[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+(\.[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+)*""" +
                """@([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,63}$""",
        )
        private val UNSAFE_FILE_NAME_CHARS = Regex("""[\\/:*?"<>|]""")
        private const val MAX_FILE_NAME_TITLE_LENGTH = 50
        private val FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd")

        /** Content-Type 이 아니라 파일 앞부분을 봅니다. */
        fun isPdf(content: ByteArray): Boolean =
            content.size >= PDF_MAGIC.size && PDF_MAGIC.indices.all { content[it] == PDF_MAGIC[it] }

        fun isValidEmail(email: String): Boolean = email.length <= MAX_EMAIL_LENGTH && EMAIL.matches(email)

        /** 앞뒤 공백을 걷고 대소문자를 가리지 않고 합칩니다. 처음 나온 표기를 남깁니다. */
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

        /** 저장된 행에서 되살립니다. 영속 모듈의 매핑만 부릅니다. */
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
