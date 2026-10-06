package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.infra.AnalysisRequestMetrics
import com.heymoa.analysis.infra.ai.AnalysisProperties
import com.heymoa.project.application.ProjectAnalysisRequestRepository
import com.heymoa.project.domain.ProjectAnalysisPurpose
import com.heymoa.project.domain.ProjectAnalysisRequest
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
    private val projects: ProjectAnalysisRequestRepository,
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
        val project = projects.save(
            ProjectAnalysisRequest.create(
                TSID.Factory.getTsid().toString(),
                f.projectId,
                f.userId,
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                1,
                0,
                "{}",
            ),
        )
        val answered = meetings.save(
            MeetingAnalysisRequest.create(TSID.Factory.getTsid().toString(), f.noteId, f.userId, "{}")
                .apply { storeCallback(FAILED_CALLBACK, Instant.now()) },
        )
        val deadline = meeting.createdAt.plus(properties.requestTimeout)

        // 상한과 정확히 같은 시각은 아직 분석 중이다 — expired() 와 같은 경계
        assertThat(handler.record(deadline)).isZero()

        // DB 는 마이크로초까지 저장합니다. 나노초 시계로 만든 시각을 그대로 비교하면 저장 정밀도만큼 어긋납니다
        val first = deadline.plusSeconds(1).truncatedTo(ChronoUnit.MICROS)
        assertThat(handler.record(first)).isEqualTo(2)
        assertThat(meetings.findById(meeting.id)?.expiredAt).isEqualTo(first)
        assertThat(projects.findById(project.id)?.expiredAt).isEqualTo(first)
        assertThat(meetings.findById(answered.id)?.expiredAt).isNull()

        // 스케줄러가 다시 돌아도(다른 인스턴스여도) 값은 처음 것 그대로다
        assertThat(handler.record(first.plusSeconds(60))).isZero()
        assertThat(meetings.findById(meeting.id)?.expiredAt).isEqualTo(first)
        assertThat(projects.findById(project.id)?.expiredAt).isEqualTo(first)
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
        val project = projects.save(
            ProjectAnalysisRequest.create(
                TSID.Factory.getTsid().toString(),
                f.projectId,
                f.userId,
                ProjectAnalysisPurpose.CONCEPT_SUMMARY,
                1,
                0,
                "{}",
            ),
        )
        val late = meeting.createdAt.plus(properties.requestTimeout).plusSeconds(1)
        // 스윕이 후보로 읽었다고 치고, UPDATE 전에 콜백·거절이 커밋된다
        assertThat(meetings.findExpiryCandidateIds(late)).contains(meeting.id, rejected.id)
        assertThat(projects.findExpiryCandidateIds(late)).contains(project.id)
        meetings.save(meeting.apply { storeCallback(FAILED_CALLBACK, Instant.now()) })
        meetings.save(rejected.apply { reject(late, "{}") })
        projects.save(project.apply { storeCallback("{}") })

        TransactionTemplate(transactions).executeWithoutResult {
            assertThat(meetings.markExpired(meeting.id, late)).isZero()
            assertThat(meetings.markExpired(rejected.id, late)).isZero()
            assertThat(projects.markExpired(project.id, late)).isZero()
        }
        assertThat(meetings.findById(meeting.id)?.expiredAt).isNull()
        assertThat(meetings.findById(rejected.id)?.expiredAt).isNull()
        assertThat(projects.findById(project.id)?.expiredAt).isNull()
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

/** 세 영역이 모두 실패한 종결 원문입니다. 흐름 판정이 원문을 읽으므로 수신이 받아 주는 모양이어야 합니다. */
private val FAILED_CALLBACK = run {
    val failed = { region: String ->
        """{"region":"$region","status":"FAILED","error":{"code":"MODEL","message":"x"}}"""
    }
    """{"requestId":"0HZX2K7M9Q4AR","runId":"0HZX2K7M9Q4AX","noteId":"0HZX2K7M9Q4AB","projectId":"0HZX2K7M9Q4AP",""" +
        """"inputVersion":"v","status":"TERMINAL","requestedRegions":["RELATIONS","EVALUATION","SUMMARY"],""" +
        """"regions":[${failed("RELATIONS")},${failed("EVALUATION")},${failed("SUMMARY")}]}"""
}
