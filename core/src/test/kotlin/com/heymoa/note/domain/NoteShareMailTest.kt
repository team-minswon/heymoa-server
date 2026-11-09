package com.heymoa.note.domain

import com.heymoa.shared.domain.Language
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant

class NoteShareMailTest :
    DescribeSpec({
        describe("isPdf") {
            it("앞부분이 %PDF- 일 때만 PDF 로 본다") {
                NoteShareMail.isPdf("%PDF-1.7\n...".toByteArray()) shouldBe true
                NoteShareMail.isPdf("%PDF".toByteArray()) shouldBe false
                NoteShareMail.isPdf(" %PDF-1.7".toByteArray()) shouldBe false
                NoteShareMail.isPdf(ByteArray(0)) shouldBe false
            }
        }

        describe("isValidEmail") {
            it("형식이 맞는 주소만 받는다") {
                NoteShareMail.isValidEmail("a.b+c@example.co.kr") shouldBe true
                NoteShareMail.isValidEmail("no-at.example.com") shouldBe false
                NoteShareMail.isValidEmail("a@localhost") shouldBe false
                NoteShareMail.isValidEmail("a b@example.com") shouldBe false
                NoteShareMail.isValidEmail("a..b@example.com") shouldBe false
                NoteShareMail.isValidEmail(".a@example.com") shouldBe false
                NoteShareMail.isValidEmail("a@exa:mple.com") shouldBe false
                NoteShareMail.isValidEmail("a@-example.com") shouldBe false
                NoteShareMail.isValidEmail("a@example..com") shouldBe false
                NoteShareMail.isValidEmail("a@example.com\r\nBcc: x@evil.test") shouldBe false
                NoteShareMail.isValidEmail("\"x\"<a@example.com>") shouldBe false
                NoteShareMail.isValidEmail("a@" + "b".repeat(NoteShareMail.MAX_EMAIL_LENGTH) + ".com") shouldBe false
            }
        }

        describe("distinctRecipients") {
            it("공백을 걷고 대소문자를 가리지 않고 합치며 처음 표기를 남긴다") {
                NoteShareMail.distinctRecipients(listOf(" A@x.com", "a@X.com", "b@x.com")) shouldContainExactly
                    listOf("A@x.com", "b@x.com")
            }
        }

        describe("attachmentFileName") {
            it("회의명의 파일 이름 금지 글자를 바꾸고 KST 날짜를 붙인다") {
                val mail = NoteShareMail.create(
                    noteId = "N",
                    workspaceId = "W",
                    requestedBy = "U",
                    noteTitle = "Q4/계획: \"최종\"",
                    // KST 로는 다음 날
                    meetingAt = Instant.parse("2026-10-15T16:00:00Z"),
                    objectKey = "share-mails/x.pdf",
                    fileSha256 = "0".repeat(64),
                    recipientCount = 1,
                    includes = emptySet(),
                    message = null,
                )

                mail.subject(Language.EN) shouldBe "[Meeting notes] Q4/계획: \"최종\""
                mail.attachmentFileName(Language.EN) shouldBe "Meeting_notes_Q4_계획_ _최종__20261016.pdf"
                mail.attachmentFileName shouldBe "회의록_Q4_계획_ _최종__20261016.pdf"
                mail.subject shouldBe "[회의록] Q4/계획: \"최종\""
            }
        }
    })
