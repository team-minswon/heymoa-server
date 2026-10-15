package com.heymoa.note.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe

class NoteShareMailDeliveryTest :
    DescribeSpec({
        describe("NoteShareMailOutcome") {
            it("스팸 신고는 도착한 것이라 전달됨이고 SES 가 포기한 일시 반송은 실패다") {
                NoteShareMailOutcome.of(NoteShareMailRecipientStatus.COMPLAINED) shouldBe NoteShareMailOutcome.DELIVERED
                NoteShareMailOutcome.of(NoteShareMailRecipientStatus.SOFT_BOUNCED) shouldBe NoteShareMailOutcome.FAILED
                NoteShareMailOutcome.of(NoteShareMailRecipientStatus.DELAYED) shouldBe NoteShareMailOutcome.IN_PROGRESS
            }
        }

        describe("NoteShareMailFailure") {
            fun failure(status: NoteShareMailRecipientStatus, reason: String?) = NoteShareMailFailure.of(status, reason)

            it("실패가 아니면 이유가 없다") {
                failure(NoteShareMailRecipientStatus.DELIVERED, null).shouldBeNull()
                failure(NoteShareMailRecipientStatus.COMPLAINED, "abuse").shouldBeNull()
            }

            it("영구 반송은 차단 목록이면 SUPPRESSED, 그 밖은 없는 주소이고 다시 보내도 안 간다") {
                failure(NoteShareMailRecipientStatus.BOUNCED, "Permanent/OnAccountSuppressionList") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.SUPPRESSED, retryable = false)
                failure(NoteShareMailRecipientStatus.BOUNCED, "Permanent/NoEmail") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.ADDRESS_NOT_FOUND, retryable = false)
            }

            it("일시 반송은 세부 종류로 가르고 받은편지함·일시 장애만 다시 보낼 수 있다") {
                failure(NoteShareMailRecipientStatus.SOFT_BOUNCED, "Transient/MailboxFull") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.MAILBOX_FULL, retryable = true)
                failure(NoteShareMailRecipientStatus.SOFT_BOUNCED, "Transient/General") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.TEMPORARY, retryable = true)
                failure(NoteShareMailRecipientStatus.SOFT_BOUNCED, "Transient/MessageTooLarge") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.MESSAGE_TOO_LARGE, retryable = false)
                failure(NoteShareMailRecipientStatus.SOFT_BOUNCED, "Transient/AttachmentRejected") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.CONTENT_REJECTED, retryable = false)
                failure(NoteShareMailRecipientStatus.SOFT_BOUNCED, "Undetermined/Undetermined") shouldBe
                    NoteShareMailFailure(NoteShareMailFailureCode.UNKNOWN, retryable = false)
            }

            it("SES 접수 거절은 SES 오류 코드로 가른다") {
                failure(NoteShareMailRecipientStatus.FAILED, "BadRequestException")!!.code shouldBe
                    NoteShareMailFailureCode.INVALID_ADDRESS
                failure(NoteShareMailRecipientStatus.FAILED, "MessageRejected")!!.code shouldBe
                    NoteShareMailFailureCode.CONTENT_REJECTED
                failure(NoteShareMailRecipientStatus.FAILED, "Reject/Bad content")!!.code shouldBe
                    NoteShareMailFailureCode.CONTENT_REJECTED
                failure(NoteShareMailRecipientStatus.FAILED, "RenderingFailure")!!.code shouldBe
                    NoteShareMailFailureCode.UNKNOWN
            }
        }
    })
