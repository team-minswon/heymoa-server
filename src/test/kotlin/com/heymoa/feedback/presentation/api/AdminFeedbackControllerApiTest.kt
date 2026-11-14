package com.heymoa.feedback.presentation.api

import com.heymoa.feedback.application.FeedbackRepository
import com.heymoa.feedback.application.InquiryAnsweredEmail
import com.heymoa.feedback.application.ListAdminFeedbacksService
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.Operators
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager

/** 운영자 판정·처음 등록/고침/재알림·메일 끄기를 실제 DB·아웃박스·디스패처로 끝까지 본다(APP-1398). */
class AdminFeedbackControllerApiTest(
    private val fixtures: Fixtures,
    private val feedbacks: FeedbackRepository,
    private val settings: NotificationSettingsRepository,
    private val recordingSender: RecordingInvitationEmailSender,
    private val drain: OutboxDrain,
    private val jdbcTemplate: JdbcTemplate,
    private val operators: Operators,
    private val registerAnswer: RegisterFeedbackAnswerService,
    private val transactionManager: PlatformTransactionManager,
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

    @Test
    fun `첫 답변 등록이 겹쳐도 나중 답변은 수정으로 처리하고 한 번만 알린다`() {
        val operatorId = requireNotNull(admin.id)
        commitBehind(
            transactionManager,
            held = { registerAnswer(operatorId, feedbackId, "첫 답변", false) },
            blocked = {
                assertThat(registerAnswer(operatorId, feedbackId, "고친 답변", false).notified).isFalse()
            },
        )

        assertThat(feedbacks.findById(feedbackId)?.answer).isEqualTo("고친 답변")
        assertThat(notifications()).isEqualTo(1)
        assertThat(mails()).hasSize(1)
    }

    private fun list(query: String = ""): ValidatableResponse = given()
        .cookie(cookieName(), accessToken(admin))
        .get("/v1/admin/feedbacks$query")
        .then()

    @Test
    fun `전체 문의를 접수 최신순으로 문의한 사람과 함께 주고 답변 여부로 거른다`() {
        val other = fixtures.user(name = "다른 고객", email = "other@example.com")
        val newer = requireNotNull(
            feedbacks.save(Feedback.receive(requireNotNull(other.id), FeedbackKind.INCIDENT, "녹음이 끊겨요")).id,
        )
        register(admin, """{"answer":"답"}""").statusCode(200)

        list().statusCode(200)
            .body("data.feedbacks.feedbackId", contains(newer, feedbackId))
            .body("data.feedbacks[0].userId", equalTo(other.id))
            .body("data.feedbacks[0].name", equalTo("다른 고객"))
            .body("data.feedbacks[0].email", equalTo("other@example.com"))
            .body("data.feedbacks[0].kind", equalTo("INCIDENT"))
            .body("data.feedbacks[0].answer", nullValue())
            .body("data.feedbacks[1].email", equalTo("asker@example.com"))
            .body("data.feedbacks[1].answer", equalTo("답"))
            .body("data.feedbacks[1].answerSeenAt", nullValue())
            .body("data.hasMore", equalTo(false))
        list("?answered=true").statusCode(200).body("data.feedbacks.feedbackId", contains(feedbackId))
        list("?answered=false").statusCode(200).body("data.feedbacks.feedbackId", contains(newer))
    }

    @Test
    fun `한 쪽씩 주고 다음 쪽 커서로 이어 읽는다`() {
        val newer = requireNotNull(
            feedbacks.save(Feedback.receive(requireNotNull(asker.id), FeedbackKind.OTHER, "또 문의")).id,
        )

        val first = list("?limit=1").statusCode(200)
            .body("data.feedbacks.feedbackId", contains(newer))
            .body("data.hasMore", equalTo(true))
            .body("data.nextFeedbackId", equalTo(newer))
            .extract()
        val after = first.path<String>("data.nextCreatedAt")

        list("?limit=1&afterCreatedAt=$after&afterFeedbackId=$newer").statusCode(200)
            .body("data.feedbacks.feedbackId", contains(feedbackId))
            .body("data.hasMore", equalTo(false))
            .body("data.nextFeedbackId", nullValue())
    }

    @Test
    fun `감사 로그에는 문의 내용·이름·이메일을 싣지 않는다`() {
        LogCapture(ListAdminFeedbacksService::class).use { logs ->
            list("?answered=false").statusCode(200)

            assertThat(logs.lines("운영자 조회 완료"))
                .containsExactly("운영자 조회 완료: userId=${admin.id}, target=feedbacks, answered=false, count=1")
            assertThat(logs.messages().joinToString("\n"))
                .doesNotContain("녹음은 어떻게 하나요?", "asker@example.com", "operator@example.com")
        }
    }
}
