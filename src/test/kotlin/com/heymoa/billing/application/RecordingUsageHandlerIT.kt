package com.heymoa.billing.application

import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.exception.RecordingQuotaExceededException
import com.heymoa.billing.domain.BillingAnchor
import com.heymoa.billing.domain.Subscription
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.UsagePeriodKind
import com.heymoa.feedback.application.CreateFeedbackService
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.Operators
import com.heymoa.support.RepoLayout
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.billing.endPaidPeriod
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TranscriptAudioObjectStore
import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 녹음 사용량(APP-1562)을 실제 PostgreSQL 과 실제 전사 경로(시작·부착·봉인·완료·중단)로 본다. 단위는 16kHz 샘플이고, 오디오 오브젝트
 * 1_600_000 바이트가 800_000 샘플(50초)이다. 기간 귀속은 시계를 바꾸지 않고 포트에 시각을 넘겨 본다.
 */
class RecordingUsageHandlerIT(
    private val usage: RecordingUsagePort,
    private val settleTimedOut: SettleTimedOutMeetingAudioHandler,
    private val sessions: TranscriptionSessionRepository,
    private val notes: NoteRepository,
    private val getRecordingUsage: GetRecordingUsageService,
    private val start: StartTranscriptionSessionService,
    private val lifecycle: TranscriptionSessionLifecycleHandler,
    private val audioObjects: TranscriptAudioObjectStore,
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val scenario: BillingScenario,
    private val runBillingTick: RunBillingTickService,
    private val runBillingRenewalTick: RunBillingRenewalTickService,
    private val subscriptions: SubscriptionRepository,
    private val properties: BillingProperties,
    private val requestOperatorRefund: RequestOperatorRefundService,
    private val operators: Operators,
    private val pg: ScriptedBillingProvider,
    private val transactionTemplate: TransactionTemplate,
    private val transactionManager: PlatformTransactionManager,
    private val jdbcTemplate: JdbcTemplate,
    private val clock: Clock,
    private val recordingUsage: RecordingUsageRepository,
    private val createFeedback: CreateFeedbackService,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `같은 값으로 두 번 봉인해도 한 번만 세고, 더 큰 값으로 다시 봉인하면 차분만 더한다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)

        seal(sessionId)
        seal(sessionId)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))
        record(f, sessionId, objectSeq = 1, attach = false)
        seal(sessionId)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS))
        lifecycle.complete(sessionId, 1)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS))
        assertThat(countedOf(sessionId)).isEqualTo(2 * FIFTY_SECONDS)
    }

    @Test
    fun `봉인 뒤 완료가 밀려나 재부착해 이어 녹음해도 늘어난 만큼만 더한다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        // stop 이 봉인했지만 그사이 다른 기기가 붙어 완료가 밀려났다
        seal(sessionId, epoch = 1)
        lifecycle.attach(f.userId, sessionId, null)
        assertThat(lifecycle.complete(sessionId, 1)).isEqualTo(CompleteResult.SUPERSEDED)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))

        record(f, sessionId, objectSeq = 1, attach = false)
        seal(sessionId, epoch = 2)
        lifecycle.complete(sessionId, 2)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS))
        assertThat(countedOf(sessionId)).isEqualTo(2 * FIFTY_SECONDS)
    }

    /**
     * **의도된 동작이다.** 시작은 끝난(정산된) 녹음만 보고 수량을 잡지 않으므로, 잔여가 남은 동안 시작한 녹음은 진행 중인 다른 녹음이
     * 있어도 모두 통과하고 끝난 뒤 각자의 실제 길이가 더해져 제공량을 넘는다. 진행 중 회의를 끝까지 녹음하는 정책이 이미 한도 초과를
     * 허용하므로 막을 기준이 없다(예약 제거). 다음 시작은 정산된 사용이 제공량에 닿은 뒤에야 거절된다.
     * 첫 시작은 정산이 잔고 행을 갱신 중(`FOR NO KEY UPDATE` — UPDATE 가 잡는 잠금)일 때 해서, 시작이 그 행을 잠그지 않아 정산을
     * 기다리지 않음도 본다(시작은 사용 기록 INSERT 의 FK 검사 `FOR KEY SHARE` 만 그 행에 건다).
     */
    @Test
    fun `잔여가 남은 동안 시작한 녹음은 모두 통과하고 끝난 녹음만 세어 그 뒤의 시작을 거절한다`() {
        val f = enforcedNote()
        val other = fixtures.note(f.project)
        leaveRemaining(f, TEN_SECONDS)
        val periodId = requireNotNull(usage.prepare(f.workspaceId, clock.instant())).usagePeriodId
        val pool = Executors.newSingleThreadExecutor()
        val first = try {
            requireNotNull(
                transactionTemplate.execute {
                    jdbcTemplate.queryForList(
                        "select id from billing_usage_periods where id = ? for no key update",
                        periodId,
                    )
                    pool.submit<String> { startOn(f) }.get(10, TimeUnit.SECONDS)
                },
            )
        } finally {
            pool.shutdownNow()
        }
        record(f, first, objectSeq = 0)

        // 첫 녹음이 진행 중이라 정산된 사용은 그대로다 — 잔여 10초로 다른 노트도 시작한다
        val second = startOn(f, other)
        record(f, second, objectSeq = 0, note = other)
        seal(first)
        lifecycle.complete(first, 1)

        assertThatThrownBy { startOn(f, fixtures.note(f.project)) }
            .isInstanceOf(RecordingQuotaExceededException::class.java)
        seal(second)
        lifecycle.complete(second, 1)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = allowanceOf(f) - TEN_SECONDS + 2 * FIFTY_SECONDS))
        assertThat(countedOf(first)).isEqualTo(FIFTY_SECONDS)
        assertThat(countedOf(second)).isEqualTo(FIFTY_SECONDS)
    }

    /**
     * 같은 기간의 서로 다른 노트 둘이 겹쳐 정산해도 서로의 몫을 덮지 않는다. 정산은 기간 잔고를 잠그고 읽어 더하므로 뒤의 정산은 앞의 커밋을
     * 기다린 뒤 더한다 — 잠금을 빼면 뒤의 정산이 기다리지 않아(줄 서기 확인이 실패하거나) 옛 used 에 더해 한쪽 몫이 사라진다.
     */
    @Test
    fun `같은 기간의 다른 노트 두 정산이 겹쳐도 사용량은 둘의 합이다`() {
        val f = enforcedNote()
        val other = fixtures.note(f.project)
        val first = startOn(f)
        val second = startOn(f, other)
        record(f, first, objectSeq = 0)
        record(f, second, objectSeq = 0, note = other)
        record(f, second, objectSeq = 1, attach = false, note = other)

        commitBehind(transactionManager, held = { seal(first) }, blocked = { seal(second) })

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 3 * FIFTY_SECONDS))
    }

    @Test
    fun `봉인·완료된 세션에 늦은 오디오 행이 들어와 재봉인되면 늘어난 길이만큼 사용량이 는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))

        record(f, sessionId, objectSeq = 1, attach = false)
        lifecycle.resealClosed(sessionId, 500, 999)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS))
        assertThat(countedOf(sessionId)).isEqualTo(2 * FIFTY_SECONDS)
    }

    /**
     * realtime 의 봉인은 실패를 삼키므로 봉인 없이(`audio_samples` NULL) 완료·중단된 세션이 생긴다. 그 세션에 늦게 들어온 행은 봉인을 앞당기지
     * 않고(분석이 스트림의 마지막 소리를 기다린다) 사용량만 다시 정산한다.
     */
    @Test
    fun `봉인 없이 닫힌 세션에 늦은 오디오 행이 들어와 재봉인되면 봉인값은 그대로 두고 사용량에 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        lifecycle.attach(f.userId, sessionId, null)
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 0))

        record(f, sessionId, objectSeq = 0, attach = false)
        lifecycle.resealClosed(sessionId, 0, 499)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))
        assertThat(sessions.findById(sessionId)?.audioSamples).isNull()
    }

    /** 탭을 닫는 경우다 — 소리는 이미 저장됐고 stop(봉인) 없이 연결만 끊긴다. 저장된 길이만큼 센다. */
    @Test
    fun `소리가 저장된 채 stop 없이 끊긴 녹음은 저장된 길이만큼 사용량에 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        record(f, sessionId, objectSeq = 1, attach = false)

        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS))
        assertThat(countedOf(sessionId)).isEqualTo(2 * FIFTY_SECONDS)
        assertThat(getRecordingUsage(f.workspaceId, f.userId).recordingInProgress).isFalse()
    }

    @Test
    fun `회의 종료 뒤 스트림 봉인이 끝내 안 와 시간 초과로 정산하면 저장된 오디오를 사용량에 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        lifecycle.attach(f.userId, sessionId, null)
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.MEETING_ENDED)
        transactionTemplate.executeWithoutResult {
            notes.save(requireNotNull(notes.findById(f.noteId)).apply { endMeeting(clock.instant()) })
        }
        // 종료 뒤에 행만 들어왔다. 재봉인은 부르지 않는다 — 시간 초과 정산만 센다
        record(f, sessionId, objectSeq = 0, attach = false)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = 0))

        settleTimedOut.settle(f.noteId, sessionId, clock.instant().plusSeconds(1))

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))
        assertThat(countedOf(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    /**
     * codex 리뷰 2회차 6번. 준비는 노트 잠금 전이라 PAID 기간을 골랐는데, 노트 잠금을 기다리는 사이 PAID 가 회수됐다. 잠근 뒤 다시 확인해
     * 그 달 FREE 기간으로 준비부터 다시 하고 FREE 기간에 사용 기록을 연다.
     */
    @Test
    fun `노트 잠금을 기다리는 사이 PAID 가 끝나면 준비를 다시 해 FREE 기간에 사용 기록을 연다`() {
        val f = enforcedNote()
        purchase(f)
        var started: String? = null

        commitBehind(
            transactionManager,
            held = { jdbcTemplate.queryForList("select id from notes where id = ? for update", f.noteId) },
            blocked = { started = startOn(f) },
            beforeCommit = {
                awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate))
                jdbcTemplate.update(
                    "update billing_entitlement_grants set status = 'REVOKED', revoked_at = now() " +
                        "where source_kind = 'PAID'",
                )
            },
        )

        assertThat(periodIdOf(requireNotNull(started))).isEqualTo(freePeriodIdAt(f, clock.instant()))
        assertThat(paidPeriod(f)).isEqualTo(Usage(used = 0, unlimited = true))
    }

    @Test
    fun `밀려난 낮은 epoch 의 봉인은 기존 fencing 에 막혀 사용량을 바꾸지 않는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        lifecycle.attach(f.userId, sessionId, null)

        seal(sessionId, epoch = 1)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 0))
        seal(sessionId, epoch = 2)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))
    }

    @Test
    fun `10월 말에 시작한 세션은 11월에 봉인·재봉인돼도 10월 기간에 귀속되고 11월 새 세션은 11월 기간이다`() {
        val f = enforcedNote()
        val october = requireNotNull(usage.prepare(f.workspaceId, Instant.parse("2026-10-31T14:50:00Z")))
        val lateSession = TSID.Factory.getTsid().toString()
        inTx { usage.open(lateSession, october) }

        val november = requireNotNull(usage.prepare(f.workspaceId, Instant.parse("2026-10-31T15:10:00Z")))
        inTx { usage.settle(lateSession, FIFTY_SECONDS) }
        inTx { usage.settle(lateSession, 2 * FIFTY_SECONDS) }
        val novemberSession = TSID.Factory.getTsid().toString()
        inTx { usage.open(novemberSession, november) }

        assertThat(november.usagePeriodId).isNotEqualTo(october.usagePeriodId)
        assertThat(periodById(october.usagePeriodId)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS))
        assertThat(periodById(november.usagePeriodId)).isEqualTo(Usage(used = 0))
        assertThat(periodIdOf(novemberSession)).isEqualTo(november.usagePeriodId)
        assertThat(
            jdbcTemplate.queryForList(
                "select g.source_key from $PERIODS order by g.starts_at",
                String::class.java,
            ),
        ).containsExactly("FREE:2026-10", "FREE:2026-11")
    }

    @Test
    fun `FREE 에서 시작한 세션의 늦은 정산은 FREE 기간이고, PAID 가 생긴 뒤 시작은 한도 없이 PAID 기간에 쌓인다`() {
        val f = enforcedNote()
        val freeSession = startOn(f)
        record(f, freeSession, objectSeq = 0)

        purchase(f)
        val paidNote = fixtures.note(f.project)
        val paidSession = startOn(f, paidNote)
        record(f, paidSession, objectSeq = 0, note = paidNote)
        seal(freeSession)
        seal(paidSession)
        lifecycle.complete(freeSession, 1)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS))
        assertThat(paidPeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, unlimited = true))
        val view = getRecordingUsage(f.workspaceId, f.userId)
        assertThat(view.kind).isEqualTo(UsagePeriodKind.PAID)
        assertThat(view.unlimited).isTrue()
        assertThat(view.allowanceSamples).isNull()
        assertThat(view.remainingSamples).isNull()
        assertThat(view.usedSamples).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `PAID 기간은 사용량이 아무리 커도 시작을 거절하지 않고 정산은 계속 쌓인다`() {
        val f = enforcedNote()
        purchase(f)
        val first = startOn(f)
        jdbcTemplate.update("update billing_usage_periods set used_samples = 1000000000000")
        record(f, first, objectSeq = 0)
        seal(first)
        lifecycle.complete(first, 1)

        startOn(f)

        assertThat(paidPeriod(f).used).isEqualTo(1_000_000_000_000 + FIFTY_SECONDS)
    }

    @Test
    fun `PAID 지급이 회수되거나 끝나면 그 달 FREE 한도로 돌아가고 FREE 의 사용량에는 PAID 중 사용분이 없다`() {
        val f = enforcedNote()
        purchase(f)
        val paidSession = startOn(f)
        record(f, paidSession, objectSeq = 0)
        seal(paidSession)
        lifecycle.complete(paidSession, 1)
        val paidEnd = requireNotNull(
            jdbcTemplate.queryForObject(
                "select ends_at from billing_entitlement_grants where source_kind = 'PAID'",
                java.sql.Timestamp::class.java,
            ),
        ).toInstant()

        // 끝난 직후의 틈은 갱신 대기다(아래 「갱신 tick 이 틈보다 오래 멈추면…」). 틈이 지난 뒤는 Free 다
        val afterEnd = requireNotNull(
            usage.prepare(
                f.workspaceId,
                paidEnd + properties.renewalGap + Duration.ofSeconds(1),
            ),
        )
        assertThat(periodById(afterEnd.usagePeriodId)).isEqualTo(Usage(used = 0))

        jdbcTemplate.update(
            "update billing_entitlement_grants set status = 'REVOKED', revoked_at = now() where source_kind = 'PAID'",
        )
        val freeSession = startOn(f)
        assertThat(periodIdOf(freeSession)).isEqualTo(freePeriodIdAt(f, clock.instant()))
        assertThat(paidPeriod(f).used).isEqualTo(FIFTY_SECONDS)
    }

    /**
     * V04 5번. 유료 기간 끝과 갱신 tick 사이에 시작한 녹음은 Free 로 새지 않는다 — 녹음 시작이 갱신 tick 과 같은 처리기로 회차를 그 자리에서
     * 열어 갱신 대기(무제한) 기간에 귀속한다. 뒤따른 갱신 tick 은 회차를 또 열지 않고 청구는 한 번이다.
     */
    @Test
    fun `유료 기간 끝과 갱신 tick 사이에 시작한 녹음은 Free 한도를 다 썼어도 시작해 갱신 대기 기간에 쌓이고 한 번만 청구된다`() {
        val f = enforcedNote()
        leaveRemaining(f, 0)
        purchase(f)
        jdbcTemplate.endPaidPeriod(rootOf(f))

        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = allowanceOf(f)))
        assertThat(periodOf(f, "RENEWAL_PENDING")).isEqualTo(Usage(used = FIFTY_SECONDS, unlimited = true))
        assertThat(getRecordingUsage(f.workspaceId, f.userId).kind).isEqualTo(UsagePeriodKind.PAID)
        assertThat(runBillingRenewalTick(clock.instant())).isZero()
        runBillingTick(clock.instant().plusSeconds(1))
        assertThat(count("select count(*) from billing_cycles where kind = 'RENEWAL'")).isEqualTo(1)
        assertThat(pg.approvals).hasSize(2)
        assertThat(rootOf(f).status).isEqualTo(SubscriptionStatus.ACTIVE)
    }

    /**
     * 갱신 대기 중 시작한 녹음은 RENEWAL_PENDING 지급의 잔고에 쌓이고, 승인되면 같은 결제 기간의 PAID 지급이 새로 생긴다. 조회는 그 결제 기간
     * 지급들의 잔고 합을 보이므로 승인 뒤에도 그 녹음이 사라지지 않는다.
     */
    @Test
    fun `갱신 대기 중 녹음한 뒤 갱신이 승인되면 조회의 사용량에 그 녹음이 들어 있다`() {
        val f = enforcedNote()
        purchase(f)
        jdbcTemplate.endPaidPeriod(rootOf(f))
        val pendingSession = startOn(f)
        record(f, pendingSession, objectSeq = 0)
        seal(pendingSession)
        lifecycle.complete(pendingSession, 1)

        runBillingTick(clock.instant().plusSeconds(1))
        val paidNote = fixtures.note(f.project)
        val paidSession = startOn(f, paidNote)
        record(f, paidSession, objectSeq = 0, note = paidNote)
        seal(paidSession)

        assertThat(count("select count(*) from billing_entitlement_grants where source_kind = 'PAID'")).isEqualTo(2)
        assertThat(periodIdOf(paidSession)).isNotEqualTo(periodIdOf(pendingSession))
        val view = getRecordingUsage(f.workspaceId, f.userId)
        assertThat(view.kind).isEqualTo(UsagePeriodKind.PAID)
        assertThat(view.period).isEqualTo(rootOf(f).currentPeriod)
        assertThat(view.usedSamples).isEqualTo(2 * FIFTY_SECONDS)
    }

    @Test
    fun `갱신 대기 틈에 연 갱신이 확정 거절되면 미납 유예 동안 Pro 로 시작하고 유예가 끝나면 Free 한도로 거절된다`() {
        val f = enforcedNote()
        leaveRemaining(f, 0)
        purchase(f)
        jdbcTemplate.endPaidPeriod(rootOf(f))
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)

        startOn(f)
        runBillingTick(clock.instant().plusSeconds(1))

        val pastDue = rootOf(f)
        assertThat(pastDue.status).isEqualTo(SubscriptionStatus.PAST_DUE)
        startOn(f, fixtures.note(f.project))
        runBillingRenewalTick(requireNotNull(pastDue.pastDueEndsAt))

        val root = rootOf(f)
        assertThat(root.status).isEqualTo(SubscriptionStatus.ENDED)
        assertThat(root.closedReason).isEqualTo(SubscriptionClosedReason.UNPAID)
        assertThatThrownBy { startOn(f, fixtures.note(f.project)) }
            .isInstanceOf(RecordingQuotaExceededException::class.java)
    }

    @Test
    fun `해지 예약한 구독은 기간 끝에 바로 Free 한도로 시작을 거절하고 갱신을 열지 않는다`() = assertFreeRightAfterPeriodEnd(
        "update billing_subscriptions set cancel_at_period_end = true where workspace_id = ?",
    )

    /** 결제자가 떠나면 청구 중단 리스너가 카드를 REVOKED 로 내린다. 해지 예약 플래그 없이 수단만 없는 상태를 본다. */
    @Test
    fun `결제 수단이 없는 구독은 기간 끝에 바로 Free 한도로 시작을 거절하고 갱신을 열지 않는다`() = assertFreeRightAfterPeriodEnd(
        "update billing_payment_methods set status = 'REVOKED' " +
            "where subscription_id = (select id from billing_subscriptions where workspace_id = ?)",
    )

    /** 틈을 갱신 대기로 보는 것은 `billing.renewal-gap` 까지다. 갱신 tick 이 그보다 오래 멈추면 새 시작은 Free 기간이다. */
    @Test
    fun `갱신 tick 이 틈보다 오래 멈추면 새 시작은 Free 기간이고 회차를 열지 않는다`() {
        val f = enforcedNote()
        purchase(f)
        val end = requireNotNull(rootOf(f).currentPeriod).end

        val late = requireNotNull(usage.prepare(f.workspaceId, end + properties.renewalGap + Duration.ofSeconds(1)))
        val inGap = requireNotNull(usage.prepare(f.workspaceId, end + Duration.ofSeconds(1)))

        assertThat(sourceKindOfPeriod(late.usagePeriodId)).isEqualTo("FREE")
        assertThat(sourceKindOfPeriod(inGap.usagePeriodId)).isEqualTo("RENEWAL_PENDING")
        assertThat(count("select count(*) from billing_cycles where kind = 'RENEWAL'")).isEqualTo(1)
    }

    /**
     * V04 26번. 같은 달에 Free 한도를 먼저 다 쓰고 구매한 뒤 운영자 환불로 Free 로 돌아가면, 그 달 Free 기간의 사용량은 구매 전 그대로이고 새
     * 녹음은 거절된다(유료 중 사용분은 Free 에 없다). 기간 끝 종료로 돌아가는 경우는 「해지 예약한 구독은 기간 끝에 바로 Free…」가 같은 달로 본다.
     */
    @Test
    fun `Free 한도를 다 쓴 달에 구매한 뒤 환불되면 그 달 Free 사용량이 그대로이고 새 녹음을 거절한다`() {
        val f = enforcedNote()
        leaveRemaining(f, 0)
        val before = freePeriod(f)
        purchase(f)
        val paidSession = startOn(f)
        record(f, paidSession, objectSeq = 0)
        seal(paidSession)
        lifecycle.complete(paidSession, 1)
        operators.allow(f.userId)
        val paymentId = requireNotNull(
            jdbcTemplate.queryForObject(
                "select id from billing_payment_attempts where status = 'SUCCEEDED'",
                String::class.java,
            ),
        )

        requestOperatorRefund(RequestOperatorRefundCommand(f.userId, paymentId, "문의 환불", "refund-1"))
        runBillingTick(clock.instant().plusSeconds(1))

        assertThat(rootOf(f).closedReason).isEqualTo(SubscriptionClosedReason.REFUNDED)
        assertThat(freePeriod(f)).isEqualTo(before)
        assertThat(before.used).isEqualTo(allowanceOf(f))
        assertThat(paidPeriod(f)).isEqualTo(Usage(used = FIFTY_SECONDS, unlimited = true))
        assertThatThrownBy { startOn(f, fixtures.note(f.project)) }
            .isInstanceOf(RecordingQuotaExceededException::class.java)
    }

    @Test
    fun `노트를 지워도 사용 기록과 사용량은 그대로다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)

        jdbcTemplate.update("delete from notes where id = ?", f.noteId)

        assertThat(count("select count(*) from transcription_sessions")).isZero()
        assertThat(countedOf(sessionId)).isEqualTo(FIFTY_SECONDS)
        assertThat(freePeriod(f).used).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `집행 대상이 아닌 공간은 시작·봉인·완료를 해도 사용량 표와 결제 root 에 행이 없다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        assertThat(count("select count(*) from billing_usage_sessions")).isZero()
        assertThat(count("select count(*) from billing_usage_periods")).isZero()
        assertThat(count("select count(*) from billing_subscriptions")).isZero()
        assertThat(getRecordingUsage(f.workspaceId, f.userId).enforced).isFalse()
    }

    /**
     * 집행 목록에 있어도 기본 공급자의 어댑터가 상점을 선언하지 않으면(판매 개시 전 `*`·시험 공간 id) 판매 불가다. 결제가 열리기 전에는 한도로
     * 막지 않으므로 녹음은 사용량 대상이 아니고 행도 만들지 않으며, 조회도 `enforced=false` 다(집행 목록이 빌 때와 같다).
     */
    @Test
    fun `집행 목록에 있어도 PG 어댑터가 없으면 녹음은 한도 없이 시작하고 사용량 표에 행이 없으며 조회는 enforced=false 다`() {
        val f = enforcedNote()
        pg.merchantScope = null

        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        assertThat(count("select count(*) from billing_usage_sessions")).isZero()
        assertThat(count("select count(*) from billing_usage_periods")).isZero()
        assertThat(count("select count(*) from billing_subscriptions")).isZero()
        assertThat(getRecordingUsage(f.workspaceId, f.userId).enforced).isFalse()
    }

    /**
     * `*` 는 목록에 없는 공간도 대상으로 삼는다. 처음 녹음하는 기존 공간에서 둘이 시작하면 둘 다 root 를 여는 workspace 잠금에 줄 선다 — 시험이
     * 그 잠금을 쥔 채 두 대기자를 확인하고 풀어, 둘이 실제로 겹친 채 root·지급·잔고를 하나씩만 만드는 것을 본다.
     */
    @Test
    fun `집행 목록이 전체면 처음 녹음하는 공간에서 동시에 둘이 시작해도 root·지급·잔고가 하나씩 생긴다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val other = fixtures.note(f.project)
        enforced.enforce(BillingProperties.ALL_WORKSPACES)
        try {
            val sessions = behindWorkspaceLock(f.workspaceId, { startOn(f) }, { startOn(f, other) })

            assertThat(sessions).doesNotHaveDuplicates()
            val where = "s.workspace_id = '${f.workspaceId}'"
            assertThat(count("select count(*) from billing_subscriptions s where $where")).isEqualTo(1)
            assertThat(
                count(
                    "select count(*) from billing_entitlement_grants g join billing_subscriptions s on s.id = g.subscription_id where $where",
                ),
            ).isEqualTo(1)
            assertThat(count("select count(*) from $PERIODS where $where")).isEqualTo(1)
            assertThat(
                count("select count(*) from billing_usage_sessions where workspace_id = '${f.workspaceId}'"),
            ).isEqualTo(2)
            assertThat(getRecordingUsage(f.workspaceId, f.userId).enforced).isTrue()
        } finally {
            enforced.release(BillingProperties.ALL_WORKSPACES)
        }
    }

    /** 구매 시작과 그 공간의 첫 녹음 시작이 같은 workspace 잠금에 줄 서면 root 하나에 계약 하나다(녹음은 계약을 만들지 않는다). */
    @Test
    fun `구매 시작과 첫 녹음 시작이 겹쳐도 root 와 계약이 하나씩 생긴다`() {
        val f = enforcedNote()
        val team = BillingScenario.Team(f.workspaceId, "", listOf(f.userId), f.userId)

        behindWorkspaceLock(f.workspaceId, { scenario.create(team).setupId }, { startOn(f) })

        val where = "s.workspace_id = '${f.workspaceId}'"
        assertThat(count("select count(*) from billing_subscriptions s where $where")).isEqualTo(1)
        assertThat(
            count(
                "select count(*) from billing_contracts c join billing_subscriptions s on s.id = c.subscription_id where $where",
            ),
        ).isEqualTo(1)
        assertThat(count("select count(*) from $PERIODS where $where")).isEqualTo(1)
    }

    @Test
    fun `오디오 없이 닫힌 세션은 사용량을 바꾸지 않고 진행 중 녹음 표시에서 빠진다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        assertThat(getRecordingUsage(f.workspaceId, f.userId).recordingInProgress).isTrue()

        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        assertThat(freePeriod(f)).isEqualTo(Usage(used = 0))
        assertThat(countedOf(sessionId)).isZero()
        assertThat(getRecordingUsage(f.workspaceId, f.userId).recordingInProgress).isFalse()
    }

    @Test
    fun `한도 미만이면 시작하고 진행 중 녹음은 한도를 넘겨도 끝까지 세며, 한도에 닿은 뒤의 시작은 거절한다`() {
        val f = enforcedNote()
        val other = fixtures.note(f.project)
        leaveRemaining(f, ONE_MINUTE)
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        record(f, sessionId, objectSeq = 1, attach = false)

        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        val allowance = allowanceOf(f)
        assertThat(freePeriod(f)).isEqualTo(Usage(used = allowance - ONE_MINUTE + 2 * FIFTY_SECONDS))
        assertThat(getRecordingUsage(f.workspaceId, f.userId).remainingSamples).isZero()
        assertThatThrownBy { startOn(f, other) }.isInstanceOf(RecordingQuotaExceededException::class.java)
        assertThat(count("select count(*) from transcription_sessions where note_id = '${other.id}'")).isZero()
    }

    /**
     * 정책 결정 대기(진행판 11번) — 바뀌면 이 시험을 같이 바꾼다. 지금은 한도 검사가 새 녹음 세션마다 걸리고 일시정지는 세션을 끝내므로,
     * 한도를 넘긴 채 끝까지 녹음한 회의는 같은 회의라도 다시 시작하지 못한다.
     */
    @Test
    fun `한도를 넘긴 채 끝낸 회의를 같은 노트에서 다시 시작하면 거절한다`() {
        val f = enforcedNote()
        leaveRemaining(f, ONE_MINUTE)
        val sessionId = startOn(f)
        record(f, sessionId, objectSeq = 0)
        record(f, sessionId, objectSeq = 1, attach = false)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)
        val sessionsBefore = count("select count(*) from transcription_sessions where note_id = '${f.noteId}'")

        assertThatThrownBy { startOn(f) }.isInstanceOf(RecordingQuotaExceededException::class.java)

        // 진행 중이던 녹음은 한도를 넘겨도 끝까지 셌다
        assertThat(freePeriod(f)).isEqualTo(Usage(used = allowanceOf(f) - ONE_MINUTE + 2 * FIFTY_SECONDS))
        assertThat(count("select count(*) from transcription_sessions where note_id = '${f.noteId}'"))
            .isEqualTo(sessionsBefore)
    }

    /**
     * `contract.md` 「운영자 환불 전 조건 확인」의 두 SQL 을 문서에서 그대로 읽어 실제 DB 에 돌린다. 운영자가 환불을 판단할 때 쓰는 값이라
     * 문서의 SQL 이 코드의 합계·약관의 기한과 어긋나면 여기서 드러난다. `<paymentId>`·`<feedbackId>` 만 바꿔 넣는다.
     */
    @Test
    fun `운영자 환불 판정 SQL 은 코드의 유료 기간 합계·승인일 다음 8일 0시 기한을 주고 문의 뒤에 끝난 녹음을 뺀다`() {
        val f = enforcedNote()
        purchase(f)
        val paymentId = requireNotNull(
            jdbcTemplate.queryForObject(
                "select id from billing_payment_attempts where status = 'SUCCEEDED'",
                String::class.java,
            ),
        )
        recorded(f, f.note)
        val deleted = fixtures.note(f.project)
        recorded(f, deleted)
        // 노트가 지워져 전사 세션이 없다 — 끝 시각은 사용 기록의 마지막 정산 시각이다
        jdbcTemplate.update("delete from notes where id = ?", deleted.id)
        val feedbackId = requireNotNull(createFeedback(f.userId, FeedbackKind.BILLING, "환불 문의").id)
        recorded(f, fixtures.note(f.project))
        val (checkSql, atInquirySql) = refundCheckSql()

        val check = jdbcTemplate.queryForMap(checkSql.replace("<paymentId>", paymentId))
        val atInquiry = jdbcTemplate.queryForMap(
            atInquirySql.replace("<paymentId>", paymentId).replace("<feedbackId>", feedbackId),
        )

        val root = rootOf(f)
        val codeSum =
            recordingUsage.sumUsedSamplesOfPaidPeriod(requireNotNull(root.id), requireNotNull(root.currentPeriod))
        assertThat(codeSum).isEqualTo(3 * FIFTY_SECONDS)
        assertThat(check["used_hours"] as BigDecimal).isEqualByComparingTo(hours(codeSum))
        val approvedAt = (check["approved_at"] as Timestamp).toInstant()
        val deadline = LocalDate.ofInstant(approvedAt, BillingAnchor.SEOUL).plusDays(8)
        assertThat((check["refund_deadline"] as Timestamp).toInstant())
            .isEqualTo(deadline.atStartOfDay(BillingAnchor.SEOUL).toInstant())
        assertThat(atInquiry["used_hours_at_inquiry"] as BigDecimal).isEqualByComparingTo(hours(2 * FIFTY_SECONDS))
    }

    // ── 준비 ──────────────────────────────────────────────

    /**
     * 공간 행을 잠근 채 [tasks] 를 띄우고, 모두가 그 잠금 뒤에 줄 선 것을 DB 로 확인한 뒤 푼다. 잠금 앞에서 끝나 버린 작업이 있으면 실패한다 —
     * 「둘이 겹쳤다」가 시험의 전제다.
     */
    private fun behindWorkspaceLock(workspaceId: String, vararg tasks: () -> String): List<String> {
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            val futures = requireNotNull(
                transactionTemplate.execute {
                    jdbcTemplate.queryForList("select id from workspaces where id = ? for update", workspaceId)
                    val futures = tasks.map { task -> pool.submit<String> { task() } }
                    awaitLockWaiters(jdbcTemplate, backendPid(jdbcTemplate), count = tasks.size)
                    check(futures.none { it.isDone }) { "줄 선 작업이 잠금을 쥔 트랜잭션 커밋 전에 끝났습니다." }
                    futures
                },
            )
            return futures.map { it.get(20, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun enforcedNote(): MemberWithNote =
        fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { enforced.enforce(it.workspaceId) }

    private fun startOn(f: MemberWithNote, note: Note = f.note): String =
        start(StartTranscriptionSessionCommand(f.userId, requireNotNull(note.id))).session.sessionId

    /** 처음이면 붙여 ACTIVE·epoch 1 로 만들고, 50초짜리 오브젝트를 하나 넣는다. */
    private fun record(
        f: MemberWithNote,
        sessionId: String,
        objectSeq: Int,
        attach: Boolean = true,
        note: Note = f.note,
    ) {
        if (attach) lifecycle.attach(f.userId, sessionId, null)
        audioObjects.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = objectSeq,
                s3Key = "audio/${note.id}/$sessionId/$objectSeq.pcm",
                bytes = FIFTY_SECONDS * 2,
                checksum = "c",
                firstChunkSeq = objectSeq * 500,
                lastChunkSeq = objectSeq * 500 + 499,
                captureStartSamples = objectSeq * FIFTY_SECONDS,
                epoch = 1,
            ),
        )
    }

    private fun seal(sessionId: String, epoch: Int? = null) = lifecycle.sealAudio(
        sessionId,
        finalChunkSeq = null,
        durableThroughSeq = 0,
        captureSpanHint = 0,
        epoch = epoch,
        cause = SealCause.STOPPED,
    )

    /** 유료 구매를 끝까지(등록 → 인증 → complete → tick 승인) 돌려 PAID 지급을 만든다. */
    private fun purchase(f: MemberWithNote) {
        scenario.completed(BillingScenario.Team(f.workspaceId, f.workspace.name, listOf(f.userId), f.userId))
        runBillingTick()
        assertThat(count("select count(*) from billing_entitlement_grants where source_kind = 'PAID'")).isEqualTo(1)
    }

    /** 이번 달 FREE 기간을 만들고 잔여가 [remaining] 이 되게 사용량을 채운다. */
    private fun leaveRemaining(f: MemberWithNote, remaining: Long) {
        val target = requireNotNull(usage.prepare(f.workspaceId, clock.instant()))
        jdbcTemplate.update(
            "update billing_usage_periods set used_samples = allowance_samples - ? where id = ?",
            remaining,
            target.usagePeriodId,
        )
    }

    /** [note] 에서 50초를 녹음하고 stop(봉인)·완료까지 끝낸다. */
    private fun recorded(f: MemberWithNote, note: Note) {
        val sessionId = startOn(f, note)
        record(f, sessionId, objectSeq = 0, note = note)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)
    }

    /** `contract.md` 의 운영자 환불 판정 SQL 둘(판정·문의 시각 기준)을 문서에 적힌 그대로 읽는다. */
    private fun refundCheckSql(): Pair<String, String> {
        val doc = RepoLayout.current.file("docs/issues/PRO-75-billing/contract.md").readText()
        fun quoted(start: String) = Regex("`(" + Regex.escape(start) + "[^`]*)`").findAll(doc).single().groupValues[1]
        return quoted("SELECT a.approved_at") to quoted("SELECT round(coalesce(sum(u.counted_samples)")
    }

    /** 문서 SQL 과 같은 환산(16,000 샘플 = 1초, 소수 둘째 자리 반올림). */
    private fun hours(samples: Long): BigDecimal =
        BigDecimal(samples).divide(BigDecimal(PER_SECOND * 3_600), 2, RoundingMode.HALF_UP)

    private fun <T> inTx(block: () -> T): T? = transactionTemplate.execute { block() }

    private fun rootOf(f: MemberWithNote): Subscription = requireNotNull(subscriptions.findByWorkspaceId(f.workspaceId))

    /** Free 한도를 다 쓴 공간이 구매한 뒤 [halt] 로 갱신을 막고 기간을 끝낸다. 틈에도 Free 한도로 거절되고 갱신 회차가 열리지 않는다. */
    private fun assertFreeRightAfterPeriodEnd(halt: String) {
        val f = enforcedNote()
        leaveRemaining(f, 0)
        purchase(f)
        jdbcTemplate.update(halt, f.workspaceId)
        jdbcTemplate.endPaidPeriod(rootOf(f))

        assertThatThrownBy { startOn(f) }.isInstanceOf(RecordingQuotaExceededException::class.java)
        assertThat(getRecordingUsage(f.workspaceId, f.userId).kind).isEqualTo(UsagePeriodKind.FREE)
        assertThat(count("select count(*) from billing_cycles where kind = 'RENEWAL'")).isZero()
    }

    // ── 읽기 ──────────────────────────────────────────────

    data class Usage(val used: Long, val unlimited: Boolean = false)

    private fun freePeriod(f: MemberWithNote): Usage = periodOf(f, "FREE")

    private fun freePeriodIdAt(f: MemberWithNote, at: Instant): String = requireNotNull(
        jdbcTemplate.queryForList(
            "select p.id from $PERIODS " +
                "where s.workspace_id = ? and g.source_kind = 'FREE' and g.starts_at <= ? and g.ends_at > ?",
            String::class.java,
            f.workspaceId,
            java.sql.Timestamp.from(at),
            java.sql.Timestamp.from(at),
        ).singleOrNull(),
    )

    private fun paidPeriod(f: MemberWithNote): Usage = periodOf(f, "PAID")

    private fun periodOf(f: MemberWithNote, kind: String): Usage = jdbcTemplate.query(
        "select p.used_samples, p.allowance_samples from $PERIODS where s.workspace_id = ? and g.source_kind = ?",
        { rs, _ -> Usage(rs.getLong(1), rs.getObject(2) == null) },
        f.workspaceId,
        kind,
    ).single()

    private fun periodById(id: String): Usage = jdbcTemplate.query(
        "select used_samples, allowance_samples from billing_usage_periods where id = ?",
        { rs, _ -> Usage(rs.getLong(1), rs.getObject(2) == null) },
        id,
    ).single()

    private fun allowanceOf(f: MemberWithNote): Long = requireNotNull(
        jdbcTemplate.queryForObject(
            "select p.allowance_samples from $PERIODS where s.workspace_id = ? and g.source_kind = 'FREE'",
            Long::class.java,
            f.workspaceId,
        ),
    )

    private fun sourceKindOfPeriod(periodId: String): String = requireNotNull(
        jdbcTemplate.queryForObject("select g.source_kind from $PERIODS where p.id = ?", String::class.java, periodId),
    )

    private fun countedOf(sessionId: String): Long = requireNotNull(
        jdbcTemplate.queryForObject(
            "select counted_samples from billing_usage_sessions where session_id = ?",
            Long::class.java,
            sessionId,
        ),
    )

    private fun periodIdOf(sessionId: String): String = requireNotNull(
        jdbcTemplate.queryForObject(
            "select usage_period_id from billing_usage_sessions where session_id = ?",
            String::class.java,
            sessionId,
        ),
    )

    private fun count(sql: String): Int = requireNotNull(jdbcTemplate.queryForObject(sql, Int::class.java))

    companion object {
        private const val PERIODS = "billing_usage_periods p join billing_entitlement_grants g on g.id = p.grant_id " +
            "join billing_subscriptions s on s.id = p.subscription_id"
        private const val PER_SECOND = 16_000L
        private const val FIFTY_SECONDS = 50 * PER_SECOND
        private const val ONE_MINUTE = 60 * PER_SECOND
        private const val TEN_SECONDS = 10 * PER_SECOND
    }
}
