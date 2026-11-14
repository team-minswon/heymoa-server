package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.FeedbackRepository
import com.heymoa.feedback.application.MarkFeedbackAnswersSeenService
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 읽음 처리는 일괄 갱신 쿼리라 JPA 매핑만으로는 안 보인다. 실제 DB 에서 범위·멱등·답 고침을 본다. */
class FeedbackRepositoryIT(
    private val feedbacks: FeedbackRepository,
    private val markAnswersSeen: MarkFeedbackAnswersSeenService,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val now = Instant.now().truncatedTo(ChronoUnit.MICROS)

    private fun feedback(userId: String): String =
        requireNotNull(feedbacks.save(Feedback.receive(userId, FeedbackKind.QUESTION, "질문")).id)

    // 운영자가 DB 에 답을 넣는 것과 같다.
    private fun answer(feedbackId: String, at: Instant) {
        jdbcTemplate.update(
            "UPDATE feedbacks SET answer = '답', answered_at = ? WHERE id = ?",
            Timestamp.from(at),
            feedbackId,
        )
    }

    // 운영자가 DB 에서 `now()` 로 답을 고친 것과 같다. 앞선 읽음 처리 트랜잭션보다 늦다.
    private fun reanswerNow(feedbackId: String) {
        jdbcTemplate.update("UPDATE feedbacks SET answer = '고친 답', answered_at = now() WHERE id = ?", feedbackId)
    }

    // 서비스 빈을 거쳐 운영 경로의 트랜잭션까지 본다.
    private fun mark(userId: String) = markAnswersSeen(userId)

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

        assertThat(mark(me)).isZero()

        reanswerNow(id)
        assertThat(seen(me)[id]).isFalse()
        assertThat(mark(me)).isEqualTo(1)
        assertThat(seen(me)[id]).isTrue()
    }

    @Test
    fun `답변 시각이 미래로 잘못 들어가 있으면 읽음 시각을 끌어오지 않는다`() {
        val me = requireNotNull(fixtures.user().id)
        val id = feedback(me)
        answer(id, now.plusSeconds(3600))

        mark(me)
        assertThat(seen(me)[id]).isFalse()

        // 운영자가 시각을 바로잡으면, 그 전에 연 것은 이미 본 것으로 친다.
        answer(id, now.minusSeconds(60))
        assertThat(seen(me)[id]).isTrue()
    }

    @Test
    fun `먼저 시작한 트랜잭션에서 답을 고쳐도 그사이 읽은 답보다 새 답이다`() {
        val me = requireNotNull(fixtures.user().id)
        val id = feedback(me)
        val transaction = TransactionTemplate(transactionManager)
        val pool = Executors.newSingleThreadExecutor()
        try {
            transaction.executeWithoutResult {
                jdbcTemplate.execute("SELECT now()")
                pool.submit {
                    transaction.executeWithoutResult {
                        feedbacks.registerAnswer(id, "앞 답변")
                        feedbacks.markAnswersSeen(me)
                    }
                }.get(10, TimeUnit.SECONDS)

                feedbacks.registerAnswer(id, "고친 답변")
            }
        } finally {
            pool.shutdownNow()
        }

        assertThat(seen(me)[id]).isFalse()
    }

    @Test
    fun `읽음 처리가 답변 갱신 잠금 뒤에 기다리면 갱신된 답을 읽음으로 남긴다`() {
        val me = requireNotNull(fixtures.user().id)
        val id = feedback(me)
        answer(id, now.minusSeconds(60))

        commitBehind(
            transactionManager,
            held = {
                jdbcTemplate.queryForObject("SELECT id FROM feedbacks WHERE id = ? FOR UPDATE", String::class.java, id)
            },
            blocked = { mark(me) },
            beforeCommit = { feedbacks.registerAnswer(id, "고친 답변") },
        )

        assertThat(seen(me)[id]).isTrue()
    }
}
