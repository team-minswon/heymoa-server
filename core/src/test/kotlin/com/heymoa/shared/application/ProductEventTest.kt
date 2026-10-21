package com.heymoa.shared.application

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch

class ProductEventTest :
    DescribeSpec({
        val reminder = mapOf<String, Any>("idle_days" to 7, "late" to false)

        it("알림·메일 사건 세 이름을 과거형 snake_case wire 이름으로 둔다") {
            val wires = ProductEventName.entries.map { it.wire }

            wires shouldContainAll
                listOf("meeting_paused_reminder_sent", "notification_mail_skipped", "email_unsubscribed")
            // 과거형: 마지막 낱말(가입의 `up` 은 그 앞)이 -ed 이거나 불규칙 과거 `sent`
            wires.forEach { it shouldMatch Regex("[a-z]+(_[a-z]+)*_([a-z]+ed|sent)(_up)?") }
        }

        it("세 사건의 속성 키 집합을 정한다") {
            ProductEventName.MEETING_PAUSED_REMINDER_SENT.rules!!.keys shouldBe setOf("idle_days", "late")
            ProductEventName.NOTIFICATION_MAIL_SKIPPED.rules!!.keys shouldBe setOf("kind", "reason")
            ProductEventName.EMAIL_UNSUBSCRIBED.rules!!.keys shouldBe setOf("kind", "via")
        }

        it("규칙에 맞는 속성은 받는다") {
            shouldNotThrowAny {
                ProductEvent(ProductEventName.MEETING_PAUSED_REMINDER_SENT, "U1", "W1", reminder)
                ProductEvent(
                    ProductEventName.NOTIFICATION_MAIL_SKIPPED,
                    "U1",
                    properties = mapOf("kind" to "meeting_paused_reminder", "reason" to "opted_out"),
                )
                ProductEvent(
                    ProductEventName.EMAIL_UNSUBSCRIBED,
                    "U1",
                    properties = mapOf(
                        "kind" to "invitation",
                        "via" to "one_click",
                    ),
                )
            }
        }

        it("정한 키가 빠지거나 더 있으면 거절한다") {
            shouldThrow<IllegalArgumentException> {
                ProductEvent(ProductEventName.MEETING_PAUSED_REMINDER_SENT, "U1", "W1", mapOf("idle_days" to 7))
            }
            shouldThrow<IllegalArgumentException> {
                ProductEvent(ProductEventName.MEETING_PAUSED_REMINDER_SENT, "U1", "W1", reminder + ("stage" to 1))
            }
        }

        it("값이 enum·개수·참거짓 규칙과 다르면 거절한다") {
            listOf(
                ProductEventName.MEETING_PAUSED_REMINDER_SENT to mapOf("idle_days" to -1, "late" to false),
                ProductEventName.MEETING_PAUSED_REMINDER_SENT to mapOf("idle_days" to "7", "late" to false),
                ProductEventName.MEETING_PAUSED_REMINDER_SENT to mapOf("idle_days" to 7, "late" to "false"),
                ProductEventName.NOTIFICATION_MAIL_SKIPPED to mapOf("kind" to "invitation", "reason" to "bounced"),
                ProductEventName.NOTIFICATION_MAIL_SKIPPED to mapOf("kind" to "회의 리마인더", "reason" to "muted"),
                ProductEventName.EMAIL_UNSUBSCRIBED to mapOf("kind" to "invitation", "via" to "web"),
            ).forEach { (name, properties) ->
                shouldThrow<IllegalArgumentException> { ProductEvent(name, "U1", "W1", properties) }
            }
        }

        it("노트 id·이메일·이름·제목 속성은 어느 사건이든 거절한다") {
            listOf(
                "noteId",
                "note_id",
                "email",
                "recipient_email",
                "name",
                "user_name",
                "title",
                "note_title",
            ).forEach { key ->
                shouldThrow<IllegalArgumentException> {
                    ProductEvent(ProductEventName.INVITATION_EMAIL_SENT, "U1", "W1", mapOf(key to "x"))
                }
                shouldThrow<IllegalArgumentException> {
                    ProductEvent(ProductEventName.MEETING_PAUSED_REMINDER_SENT, "U1", "W1", reminder + (key to "x"))
                }
            }
        }
    })
