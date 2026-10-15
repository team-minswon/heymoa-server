package com.heymoa.note.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import java.time.Instant

class NoteShareMailRecipientTest :
    DescribeSpec({
        val t0 = Instant.parse("2026-10-16T00:00:00Z")
        val t1 = t0.plusSeconds(5)
        val t2 = t0.plusSeconds(10)

        fun pending() = NoteShareMailRecipient.of("0K9GVJT2C4Q22", "a@example.com")

        describe("accept") {
            it("대기 중이면 받음으로 옮기고 보낸 시각과 메시지 id 를 남긴다") {
                val recipient = pending()

                recipient.accept("ses-1", t0)

                recipient.status shouldBe NoteShareMailRecipientStatus.ACCEPTED
                recipient.sentAt shouldBe t0
                recipient.sesMessageId shouldBe "ses-1"
                recipient.isPending shouldBe false
            }

            it("이벤트가 먼저 와 전달됐으면 상태는 그대로 두고 빈 메시지 id 만 채운다") {
                val recipient = pending()
                recipient.record(NoteShareMailRecipientStatus.DELIVERED, null, null, t1)

                recipient.accept("ses-1", t2)

                recipient.status shouldBe NoteShareMailRecipientStatus.DELIVERED
                recipient.sesMessageId shouldBe "ses-1"
                recipient.sentAt shouldBe t1
            }
        }

        describe("reject") {
            it("대기 중이면 실패로 끝내고 보낸 시각은 비워 둔다") {
                val recipient = pending()

                recipient.reject("MessageRejected", t0)

                recipient.status shouldBe NoteShareMailRecipientStatus.FAILED
                recipient.statusReason shouldBe "MessageRejected"
                recipient.sentAt shouldBe null
                recipient.isPending shouldBe false
            }
        }

        describe("record") {
            it("늦게 온 지연 이벤트가 전달을 되돌리지 못한다") {
                val recipient = pending()
                recipient.accept("ses-1", t0)
                recipient.record(NoteShareMailRecipientStatus.DELIVERED, "ses-1", null, t2) shouldBe true

                recipient.record(NoteShareMailRecipientStatus.DELAYED, "ses-1", "MailboxFull", t1) shouldBe false

                recipient.status shouldBe NoteShareMailRecipientStatus.DELIVERED
                recipient.statusChangedAt shouldBe t2
            }

            it("전달 뒤에 온 반송과 스팸 신고는 덮어쓴다") {
                val recipient = pending()
                recipient.accept("ses-1", t0)
                recipient.record(NoteShareMailRecipientStatus.DELIVERED, "ses-1", null, t1)

                recipient.record(NoteShareMailRecipientStatus.COMPLAINED, "ses-1", "abuse", t2) shouldBe true

                recipient.status shouldBe NoteShareMailRecipientStatus.COMPLAINED
                recipient.statusReason shouldBe "abuse"
            }

            it("같은 이벤트가 또 오면 바뀌는 것이 없다") {
                val recipient = pending()
                recipient.record(NoteShareMailRecipientStatus.BOUNCED, "ses-1", "Permanent/General", t1)

                recipient.record(NoteShareMailRecipientStatus.BOUNCED, "ses-1", "Permanent/General", t2) shouldBe false

                recipient.statusChangedAt shouldBe t1
            }

            it("접수 응답을 잃었어도 이벤트가 보낸 시각과 메시지 id 를 채워 재배달이 다시 보내지 않는다") {
                val recipient = pending()

                recipient.record(NoteShareMailRecipientStatus.ACCEPTED, "ses-1", null, t0)

                recipient.isPending shouldBe false
                recipient.sentAt shouldBe t0
                recipient.sesMessageId shouldBe "ses-1"
            }
        }
    })
