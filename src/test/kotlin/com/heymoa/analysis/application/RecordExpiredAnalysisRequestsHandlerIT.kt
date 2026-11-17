package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.time.temporal.ChronoUnit

class RecordExpiredAnalysisRequestsHandlerIT(
    private val handler: RecordExpiredAnalysisRequestsHandler,
    private val meetings: MeetingAnalysisRequestRepository,
    private val properties: AnalysisProperties,
    private val fixtures: Fixtures,
    private val transactions: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    @Test
    fun `한도를 넘겼는데 콜백이 없는 요청에만 만료 시각을 한 번 적는다`() {
        val f = fixtures.memberWithNote()
        val meeting = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}"),
        )
        val answered = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}")
                .apply { storeCallback(FAILED_CALLBACK, Instant.now()) },
        )
        val deadline = meeting.createdAt.plus(properties.requestTimeout)

        assertThat(handler.record(deadline)).isZero()

        val first = deadline.plusSeconds(1).truncatedTo(ChronoUnit.MICROS)
        assertThat(handler.record(first)).isEqualTo(1)
        assertThat(meetings.findById(meeting.id)?.expiredAt).isEqualTo(first)
        assertThat(meetings.findById(answered.id)?.expiredAt).isNull()

        assertThat(handler.record(first.plusSeconds(60))).isZero()
        assertThat(meetings.findById(meeting.id)?.expiredAt).isEqualTo(first)
    }

    @Test
    fun `중간 콜백만 받고 멈춘 요청도 상한을 넘기면 만료로 기록한다`() {
        val f = fixtures.memberWithNote()
        val running = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}")
                .apply { storeCallback(FAILED_CALLBACK, null) },
        )
        val late = running.createdAt.plus(properties.requestTimeout).plusSeconds(1).truncatedTo(ChronoUnit.MICROS)

        assertThat(meetings.findExpiryCandidateIds(late)).contains(running.id)
        handler.record(late)

        assertThat(meetings.findById(running.id)?.expiredAt).isEqualTo(late)
    }

    @Test
    fun `후보를 읽은 뒤 콜백이나 거절이 먼저 커밋된 행에는 만료 시각을 적지 않는다`() {
        val f = fixtures.memberWithNote()
        val meeting = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}"),
        )
        val rejected = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}"),
        )
        val late = meeting.createdAt.plus(properties.requestTimeout).plusSeconds(1)
        assertThat(meetings.findExpiryCandidateIds(late)).contains(meeting.id, rejected.id)
        meetings.save(meeting.apply { storeCallback(FAILED_CALLBACK, Instant.now()) })
        meetings.save(rejected.apply { reject(late, "{}") })

        TransactionTemplate(transactions).executeWithoutResult {
            assertThat(meetings.markExpired(meeting.id, late)).isZero()
            assertThat(meetings.markExpired(rejected.id, late)).isZero()
        }
        assertThat(meetings.findById(meeting.id)?.expiredAt).isNull()
        assertThat(meetings.findById(rejected.id)?.expiredAt).isNull()
    }

    @Test
    fun `스윕 트랜잭션이 롤백되면 카운터도 오르지 않는다`() {
        val f = fixtures.memberWithNote()
        val meeting = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}"),
        )
        val late = meeting.createdAt.plus(properties.requestTimeout).plusSeconds(1)
        val counter = Metrics.globalRegistry.counter(
            AnalysisRequestMetrics.REQUEST_EXPIRED,
            "kind",
            AnalysisRequestMetrics.KIND_MEETING,
        )
        val before = counter.count()

        TransactionTemplate(transactions).executeWithoutResult {
            assertThat(handler.record(late)).isEqualTo(1)
            it.setRollbackOnly()
        }

        assertThat(meetings.findById(meeting.id)?.expiredAt).isNull()
        assertThat(counter.count()).isEqualTo(before)
        assertThat(handler.record(late)).isEqualTo(1)
        assertThat(counter.count()).isEqualTo(before + 1)
    }
}

private val FAILED_CALLBACK = run {
    val failed = { region: String ->
        """{"region":"$region","status":"FAILED","error":{"code":"MODEL","message":"x"}}"""
    }
    """{"requestId":"0HZX2K7M9Q4AR","runId":"0HZX2K7M9Q4AX","noteId":"0HZX2K7M9Q4AB","projectId":"0HZX2K7M9Q4AP",""" +
        """"inputVersion":"v","status":"TERMINAL","requestedRegions":["RELATIONS","EVALUATION","SUMMARY"],""" +
        """"regions":[${failed("RELATIONS")},${failed("EVALUATION")},${failed("SUMMARY")}]}"""
}
