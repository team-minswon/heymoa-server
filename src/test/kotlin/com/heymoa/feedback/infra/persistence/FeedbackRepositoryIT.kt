package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.FeedbackRepository
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 읽음 처리는 일괄 갱신 쿼리라 JPA 매핑만으로는 안 보인다. 실제 DB 에서 범위·멱등·답 고침을 본다. */
class FeedbackRepositoryIT(
    private val feedbacks: FeedbackRepository,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private val now = Instant.now().truncatedTo(ChronoUnit.MICROS)

    private fun feedback(userId: String): String =
        requireNotNull(feedbacks.save(Feedback.receive(userId, FeedbackKind.QUESTION, "질문")).id)

    /** 운영자가 DB 에 답을 넣는 것과 같다. */
    private fun answer(feedbackId: String, at: Instant) {
        jdbcTemplate.update(
            "UPDATE feedbacks SET answer = '답', answered_at = ? WHERE id = ?",
            Timestamp.from(at),
            feedbackId,
        )
    }

    private fun mark(userId: String, at: Instant = now) = tx.execute { feedbacks.markAnswersSeen(userId, at) }

    private fun seen(userId: String) = feedbacks.findRecentByUserId(userId, 50).associate { it.id to it.answerSeen }

    @Test
    fun `내 답변 있는 문의만 읽음이 되고 남의 문의와 답 없는 문의는 그대로다`() {
        val me = requireNotNull(fixtures.user().id)
        val other = requireNotNull(fixtures.user().id)
        val answered = feedback(me)
        val pending = feedback(me)
        val othersAnswered = feedback(other)
        answer(answered, now.minusSeconds(60))
        answer(othersAnswered, now.minusSeconds(60))

        assertThat(mark(me)).isEqualTo(1)

        assertThat(seen(me)).isEqualTo(mapOf(answered to true, pending to false))
        assertThat(seen(other)).isEqualTo(mapOf(othersAnswered to false))
    }

    @Test
    fun `다시 불러도 바뀌는 행이 없고 답을 고치면 다시 안 읽음이 된다`() {
        val me = requireNotNull(fixtures.user().id)
        val id = feedback(me)
        answer(id, now.minusSeconds(60))
        assertThat(mark(me)).isEqualTo(1)

        assertThat(mark(me, now.plusSeconds(1))).isZero()

        answer(id, now.plusSeconds(30))
        assertThat(seen(me)[id]).isFalse()
        assertThat(mark(me, now.plusSeconds(60))).isEqualTo(1)
        assertThat(seen(me)[id]).isTrue()
    }

    @Test
    fun `답변 시각이 앱 시계보다 늦어도 읽음이 선다`() {
        val me = requireNotNull(fixtures.user().id)
        val id = feedback(me)
        answer(id, now.plusSeconds(5))

        assertThat(mark(me)).isEqualTo(1)

        assertThat(seen(me)[id]).isTrue()
    }
}
