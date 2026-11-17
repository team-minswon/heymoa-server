package com.heymoa.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.analysis.application.MeetingAnalysisRequestRepository
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant

/** 부분 인덱스는 쿼리 조건이 인덱스 조건을 증명할 때만 쓰입니다. 상태를 바인드 값으로 넘기면 조용히 표 전체를 읽습니다. */
class PartialIndexUsageIT(
    private val turns: AgentChatTurnRepository,
    private val meetingRequests: MeetingAnalysisRequestRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionTemplate: TransactionTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `회의 분석 요청 만료 스윕은 미종결 요청 부분 인덱스를 탄다`() {
        val now = Instant.now()
        val sql = sqlOf { meetingRequests.findExpiryCandidateIds(now) }

        assertThat(planOf(sql, Timestamp.from(now))).contains("idx_meeting_analysis_requests_unsettled")
    }

    @Test
    fun `채팅 턴 워치독은 살아 있는 턴 부분 인덱스를 탄다`() {
        val sql = sqlOf { turns.findAllLive() }

        assertThat(planOf(sql)).contains("uq_agent_chat_turns_live")
    }

    private fun sqlOf(block: () -> Unit): String {
        val logger = LoggerFactory.getLogger("org.hibernate.SQL") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val level = logger.level
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        try {
            block()
        } finally {
            logger.detachAppender(appender)
            logger.level = level
        }
        return appender.list.single().formattedMessage
    }

    /** 표가 비어 있으면 플래너는 늘 순차 스캔을 고릅니다. 순차 스캔을 막고 「탈 수 있는가」만 봅니다. */
    private fun planOf(sql: String, vararg args: Any): String = requireNotNull(
        transactionTemplate.execute {
            jdbcTemplate.execute("SET LOCAL enable_seqscan = off")
            jdbcTemplate.queryForList("EXPLAIN $sql", String::class.java, *args).joinToString("\n")
        },
    )
}
