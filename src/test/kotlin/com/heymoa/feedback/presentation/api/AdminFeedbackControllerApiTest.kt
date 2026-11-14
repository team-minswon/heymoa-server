package com.heymoa.feedback.presentation.api

import com.heymoa.feedback.application.FeedbackRepository
import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.Operators
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/** 운영자 판정·처음 등록/고침/재알림·메일 끄기를 실제 DB·아웃박스·디스패처로 끝까지 본다(APP-1398). */
class AdminFeedbackControllerApiTest(
    private val fixtures: Fixtures,
    private val feedbacks: FeedbackRepository,
    private val settings: NotificationSettingsRepository,
    private val recordingSender: RecordingInvitationEmailSender,
    private val drain: OutboxDrain,
    private val jdbcTemplate: JdbcTemplate,
    private val operators: Operators,
) : AbstractApiTest() {
    private lateinit var admin: User
    private lateinit var asker: User
    private lateinit var feedbackId: String

    @BeforeEach
    fun setUp() {
        admin = fixtures.user(email = "operator@example.com")
        operators.allow(requireNotNull(admin.id))
        asker = fixtures.user(email = "asker@example.com")
        feedbackId = requireNotNull(
            feedbacks.save(Feedback.receive(requireNotNull(asker.id), FeedbackKind.QUESTION, "녹음은 어떻게 하나요?")).id,
        )
        drain()
        recordingSender.reset()
    }

    private fun register(by: User, body: String): ValidatableResponse = given()
        .cookie(cookieName(), accessToken(by))
        .body(body)
        .put("/v1/admin/feedbacks/$feedbackId/answer")
        .then()

    private fun notifications(): Int = jdbcTemplate.queryForObject(
        "SELECT count(*) FROM notifications WHERE user_id = ? AND type = 'INQUIRY_ANSWERED' AND payload->>'feedbackId' = ?",
        Int::class.java,
        asker.id,
        feedbackId,
    )!!

    private fun mails(): List<InquiryAnsweredEmail> {
        drain()
        return recordingSender.sent.filterIsInstance<InquiryAnsweredEmail>()
    }

    @Test
    fun `운영자 목록에 없는 사용자는 문의가 있어도 404 이고 답이 남지 않는다`() {
        register(asker, """{"answer":"답"}""").statusCode(404).body("error.code", equalTo("NOT_FOUND"))

        assertThat(feedbacks.findById(feedbackId)?.answer).isNull()
        assertThat(notifications()).isZero()
    }

    @Test
    fun `처음 등록은 알리고, 고치면 기본으로 다시 알리지 않으며, renotify 면 다시 알린다`() {
        register(admin, """{"answer":"  왼쪽 위 버튼입니다.  "}""").statusCode(200).body("data.notified", equalTo(true))
        val first = requireNotNull(feedbacks.findById(feedbackId))
        assertThat(first.answer).isEqualTo("왼쪽 위 버튼입니다.")
        assertThat(notifications()).isEqualTo(1)
        assertThat(mails()).singleElement().satisfies({
            assertThat(it.to).isEqualTo("asker@example.com")
            assertThat(it.inquiryUrl).contains("/inquiries/$feedbackId")
        })

        register(admin, """{"answer":"고친 답"}""").statusCode(200).body("data.notified", equalTo(false))
        assertThat(feedbacks.findById(feedbackId)?.answer).isEqualTo("고친 답")
        assertThat(notifications()).isEqualTo(1)
        assertThat(mails()).hasSize(1)

        register(admin, """{"answer":"다시 고친 답","renotify":true}""").statusCode(200)
            .body("data.notified", equalTo(true))
        assertThat(notifications()).isEqualTo(2)
        assertThat(mails()).hasSize(2)
    }

    @Test
    fun `메일 모두 끄기면 인앱 알림만 생기고 메일은 나가지 않는다`() {
        settings.saveMutes(requireNotNull(asker.id), muteAll = false, muteEmail = true)

        register(admin, """{"answer":"답"}""").statusCode(200).body("data.notified", equalTo(true))

        assertThat(notifications()).isEqualTo(1)
        assertThat(mails()).isEmpty()
    }
}
