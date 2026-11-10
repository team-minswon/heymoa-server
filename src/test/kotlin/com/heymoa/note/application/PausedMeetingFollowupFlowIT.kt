package com.heymoa.note.application

import ch.qos.logback.classic.Level
import com.heymoa.analysis.application.AutoEndPausedMeetingService
import com.heymoa.analysis.application.EndMeetingHandler
import com.heymoa.note.domain.BusinessDays
import com.heymoa.note.domain.FollowupMail
import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.notification.application.MailUnsubscribeHandler
import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.ProductEvents
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.MeetingFollowupMetrics
import com.heymoa.shared.infra.MeetingFollowupProperties
import com.heymoa.shared.infra.WebProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.log.LogCapture
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.exception.MeetingAutoEndedException
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.micrometer.core.instrument.Metrics
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 중지 회의 리마인더·자동 종료·안내 메일의 재확인 규칙(PRO-67 I17·I18·I30). 서비스는 시계와 설정을 바꿔 끼우려고 직접 만든다.
 * 아웃박스는 기록만 하는 가짜를 쓴다 — 실제 저장소는 커밋 직후 발행을 걸어, 검사 밖의 소비자 빈이 같은 행을 건드린다.
 */
class PausedMeetingFollowupFlowIT(
    private val fixtures: Fixtures,
    private val notes: NoteRepository,
    private val sessions: TranscriptionSessionRepository,
    private val segments: TranscriptSegmentRepository,
    private val followups: PausedMeetingFollowupRepository,
    private val projects: ProjectReader,
    private val users: UserRepository,
    private val members: WorkspaceMemberRepository,
    private val settings: NotificationSettingsRepository,
    private val requesters: ResolveMeetingAnalysisRequesterHandler,
    private val properties: MeetingFollowupProperties,
    private val metrics: MeetingFollowupMetrics,
    private val mailMetrics: MailMetrics,
    private val productEvents: ProductEvents,
    private val cap: MailDailyCapPort,
    private val unsubscribe: MailUnsubscribeHandler,
    private val workspaces: WorkspaceRepository,
    private val sender: RecordingInvitationEmailSender,
    private val web: WebProperties,
    private val endMeetingHandler: EndMeetingHandler,
    private val transactionTemplate: TransactionTemplate,
    private val jdbc: JdbcTemplate,
    private val getNote: GetNoteService,
    private val startSession: StartTranscriptionSessionService,
    private val deleteNote: DeleteNoteService,
) : AbstractIntegrationTest() {
    // 목 14:00 KST(발송 허용 시간 안). 중지는 화 16:20 → 리마인더 수 16:20, 자동 종료 고정 기한 금 16:20
    private val now = kst("2026-10-22T14:00")
    private val pausedAt = kst("2026-10-20T16:20")
    private val live = properties.copy(dryRun = false)
    private val queued = mutableListOf<OutboxEvent>()
    private var outboxFailing = false

    @BeforeEach
    fun clear() {
        sender.reset()
        queued.clear()
        outboxFailing = false
    }

    @Test
    fun `플래그 표에 행이 없으면 접수·소비·자동 종료가 아무것도 하지 않는다`() {
        val f = paused()
        val row = rowOf(f)
        // 접수 표식을 직접 찍어 큐에 남은 메시지를 흉내 낸다
        val queuedAt = now.minusSeconds(30)
        jdbc.update("update paused_meeting_followups set reminder_queued_at = ? where id = ?", ts(queuedAt), row.id)

        // 배포 기본값(시험 모드)과, 시험 모드를 꺼도 플래그 행이 없을 때를 둘 다 본다
        listOf(properties, live).forEach { props ->
            assertThat(queue(props)()).isZero()
            assertThat(autoEnd(props)()).isZero()
        }
        send(command(row.id, f, queuedAt), live)

        assertThat(queued).isEmpty()
        assertThat(sender.sent).isEmpty()
        val after = rowOf(f)
        assertThat(after.reminder.deferReason).isEqualTo(MeetingFollowupMetrics.DEFER_FEATURE_OFF)
        assertThat(after.reminder.settledAt).isNull()
        assertThat(requireNotNull(notes.findById(f.noteId)).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
    }

    @Test
    fun `접수는 같은 사용자의 대기 행 중 가장 오래 기다린 행부터 한다`() {
        flags(produce = true)
        val first = paused()
        val second = paused(user = first.user, at = pausedAt.plus(Duration.ofHours(1)))

        val count = queue(live.copy(intakePerTick = 1))()

        assertThat(count).isEqualTo(1)
        assertThat(queued.single().aggregateId).isEqualTo(rowOf(first).id)
        assertThat(rowOf(first).reminder.queuedAt).isNotNull()
        assertThat(rowOf(second).reminder.queuedAt).isNull()
    }

    @Test
    fun `접수 로그는 아웃박스 eventId 를 싣고 소비 로그가 같은 eventId 로 이어진다`() {
        flags(produce = true, consume = true)
        val f = paused()

        val queuedLine = LogCapture(QueuePausedMeetingMailsService::class).use { logs ->
            queue(live)()
            logs.lines("중지 회의 메일 접수 완료").first { it.contains("followupId=") }
        }
        val row = rowOf(f)
        val eventId = EVENT_ID_BASE + queued.size
        assertThat(queuedLine).contains("followupId=${row.id}", "eventId=$eventId")

        val sentLine = LogCapture(SendPausedMeetingMailService::class).use { logs ->
            send(command(row.id, f, requireNotNull(row.reminder.queuedAt)).copy(eventId = eventId))
            logs.lines("중지 회의 메일 발송 완료").single()
        }
        assertThat(sentLine).contains("followupId=${row.id}", "eventId=$eventId")
    }

    @Test
    fun `커밋하지 못한 행은 접수 건수·지표·완료 줄에 들지 않고 같은 실패는 틱마다 다시 찍지 않는다`() {
        flags(produce = true)
        val f = paused()
        outboxFailing = true

        MeterCapture().use { meters ->
            LogCapture(QueuePausedMeetingMailsService::class).use { logs ->
                val service = queue(live)
                assertThat(service()).isZero()
                assertThat(service()).isZero()

                assertThat(logs.lines("중지 회의 메일 접수 실패", Level.WARN)).hasSize(1)
                assertThat(logs.lines("중지 회의 메일 접수 완료")).isEmpty()
                assertThat(meters.counter(MeetingFollowupMetrics.MAIL_QUEUED)).isZero()
                assertThat(rowOf(f).reminder.queuedAt).isNull()

                // 성공하면 기억을 지우고, 다시 실패하면 다시 찍는다
                outboxFailing = false
                assertThat(service()).isEqualTo(1)
                assertThat(meters.counter(MeetingFollowupMetrics.MAIL_QUEUED)).isEqualTo(1.0)
                jdbc.update(
                    "update paused_meeting_followups set reminder_queued_at = null where id = ?",
                    rowOf(f).id,
                )
                outboxFailing = true
                service()
                assertThat(logs.lines("중지 회의 메일 접수 실패", Level.WARN)).hasSize(2)
            }
        }
    }

    @Test
    fun `자동 종료가 같은 행에서 계속 실패하면 첫 틱만 찍는다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.minusSeconds(60))
        val failing = mockk<EndMeetingHandler>()
        every { failing.end(any()) } throws IllegalStateException("종료 실패")
        val service = autoEnd(live, end = failing)

        MeterCapture().use { meters ->
            LogCapture(AutoEndPausedMeetingService::class).use { logs ->
                assertThat(service()).isZero()
                assertThat(service()).isZero()

                assertThat(logs.lines("회의 자동 종료 실패", Level.WARN)).hasSize(1)
                assertThat(logs.lines("회의 자동 종료 완료")).isEmpty()
                assertThat(meters.counter(MeetingFollowupMetrics.AUTO_END_ENDED)).isZero()
            }
        }
        assertThat(rowOf(f).autoEndStatus.name).isEqualTo("PENDING")
    }

    @Test
    fun `예고된 회의는 확정한 기한이 든 예정 줄을 싣고 보낸 뒤 마감하고 기한을 올린다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        val row = queueOne(f)

        send(command(row.id, f, requireNotNull(row.reminder.queuedAt)))

        val email = sender.sent.single() as PausedMeetingReminderEmail
        // max(고정 기한 금 16:20, 마감 + 1영업일 금 14:00)
        val due = kst("2026-10-23T16:20")
        assertThat(email.autoEndAt).isEqualTo(due)
        assertThat(email.idleDays).isEqualTo(2)
        assertThat(email.headers).containsKeys("List-Unsubscribe", "List-Unsubscribe-Post")
        // 푸터의 알림 설정 링크는 리다이렉트 라우트 + 고정 UTM 뿐이다 — 노트 id·이메일을 싣지 않는다(APP-1346)
        assertThat(email.settingsUrl)
            .endsWith("/settings/notifications?utm_source=heymoa&utm_medium=email&utm_campaign=paused-meeting-reminder")
            .doesNotContain(row.noteId, email.to)
        val after = rowOf(f)
        assertThat(after.reminder.status.name).isEqualTo("SENT")
        assertThat(after.reminder.settledAt).isEqualTo(now)
        assertThat(after.autoEndAnnounced).isTrue()
        assertThat(after.autoEndDueAt).isEqualTo(due)
    }

    @Test
    fun `자동 종료 실행이 꺼져 있으면 예정 줄을 빼고 자동 종료를 not_announced 로 닫는다`() {
        flags(produce = true, consume = true, autoEnd = false)
        val f = paused()
        val row = queueOne(f)

        MeterCapture().use { meters ->
            LogCapture(PausedMeetingFollowupHandler::class).use { logs ->
                send(command(row.id, f, requireNotNull(row.reminder.queuedAt)))

                // 자동 종료 틱은 PENDING 만 보므로 이 전이는 리마인더 마감이 센다
                assertThat(
                    meters.counter(MeetingFollowupMetrics.AUTO_END_SKIPPED, "reason", "not_announced"),
                ).isEqualTo(1.0)
                assertThat(logs.lines("회의 자동 종료 건너뜀").single())
                    .contains("followupId=${row.id}", "reason=not_announced")
            }
        }

        assertThat((sender.sent.single() as PausedMeetingReminderEmail).autoEndAt).isNull()
        val after = rowOf(f)
        assertThat(after.autoEndAnnounced).isFalse()
        assertThat(after.autoEndStatus.name).isEqualTo("SKIPPED")
        assertThat(after.autoEndReason).isEqualTo("not_announced")
    }

    @Test
    fun `중복 배달은 접수 표식이 달라 버린다`() {
        flags(produce = true, consume = true)
        val f = paused()
        val row = queueOne(f)

        send(command(row.id, f, requireNotNull(row.reminder.queuedAt).minusSeconds(1)))

        assertThat(sender.sent).isEmpty()
        assertThat(rowOf(f).reminder.queuedAt).isEqualTo(row.reminder.queuedAt)
    }

    @Test
    fun `허용 시간 밖에 소비하면 보내지 않고 다음 허용 시각으로 이월한다`() {
        flags(produce = true, consume = true)
        val f = paused()
        val row = queueOne(f)
        val night = kst("2026-10-22T22:30")

        send(command(row.id, f, requireNotNull(row.reminder.queuedAt)), at = night)

        assertThat(sender.sent).isEmpty()
        val after = rowOf(f)
        assertThat(after.reminder.deferReason).isEqualTo(MeetingFollowupMetrics.DEFER_OUTSIDE_WINDOW)
        assertThat(after.reminder.nextAttemptAt).isEqualTo(kst("2026-10-23T10:00"))
        assertThat(after.reminder.queuedAt).isNull()
    }

    @Test
    fun `하루 상한을 넘으면 건너뛰지 않고 다음 영업일 10시로 이월하며 마감하지 않는다`() {
        flags(produce = true, consume = true)
        val f = paused()
        val row = queueOne(f)
        fillCap(f.userId, live.dailyMailCap)

        send(command(row.id, f, requireNotNull(row.reminder.queuedAt)))

        assertThat(sender.sent).isEmpty()
        val after = rowOf(f)
        assertThat(after.reminder.status.name).isEqualTo("PENDING")
        assertThat(after.reminder.settledAt).isNull()
        assertThat(after.reminder.deferReason).isEqualTo(MeetingFollowupMetrics.DEFER_DAILY_CAP)
        assertThat(after.reminder.nextAttemptAt).isEqualTo(kst("2026-10-23T10:00"))
    }

    @Test
    fun `노트가 종료됐거나 더 새로운 녹음이 있으면 닫고 재개 시도 중이면 보류한다`() {
        flags(produce = true, consume = true)
        val ended = paused()
        val endedRow = queueOne(ended)
        notes.save(note(ended).apply { endMeeting(now) })
        val resumed = paused()
        val resumedRow = queueOne(resumed)
        record(resumed, now.minusSeconds(60))
        val retrying = paused()
        val retryingRow = queueOne(retrying)
        sessions.save(TranscriptionSession.create(retrying.noteId, retrying.userId, now.plusSeconds(60)))

        listOf(ended to endedRow, resumed to resumedRow, retrying to retryingRow).forEach { (f, row) ->
            send(command(row.id, f, requireNotNull(row.reminder.queuedAt)))
        }

        assertThat(sender.sent).isEmpty()
        assertThat(rowOf(ended).closedReason).isEqualTo("ended")
        assertThat(rowOf(resumed).closedReason).isEqualTo("superseded")
        val held = rowOf(retrying)
        assertThat(held.closedAt).isNull()
        assertThat(held.reminder.status.name).isEqualTo("PENDING")
        assertThat(held.reminder.queuedAt).isNull()
    }

    @Test
    fun `이메일 없음·멤버 아님·설정 끔은 건너뜀으로 마감한다`() {
        flags(produce = true, consume = true)
        val noEmail = paused()
        val noEmailUser = fixtures.user(email = "")
        jdbc.update(
            "update paused_meeting_followups set recipient_user_id = ? where note_id = ?",
            noEmailUser.id,
            noEmail.noteId,
        )
        val leaver = paused()
        jdbc.update(
            "update paused_meeting_followups set recipient_user_id = ? where note_id = ?",
            fixtures.user().id,
            leaver.noteId,
        )
        val muted = paused()
        settings.saveMutes(muted.userId, muteAll = false, muteEmail = true)

        assertThat(queue(live)()).isZero()

        assertThat(rowOf(noEmail).reminder.reason).isEqualTo("no_email")
        assertThat(rowOf(leaver).reminder.reason).isEqualTo("not_member")
        assertThat(rowOf(muted).reminder.reason).isEqualTo("muted")
        listOf(noEmail, leaver, muted).forEach { assertThat(rowOf(it).reminder.settledAt).isEqualTo(now) }
    }

    @Test
    fun `받는 주소 탓 거절은 건너뜀으로 마감하고 예약을 돌린다`() {
        flags(produce = true, consume = true)
        val f = paused()
        val row = queueOne(f)
        sender.failNextSend(EmailRejectedException("BadRequestException", byRecipient = true))

        send(command(row.id, f, requireNotNull(row.reminder.queuedAt)))

        assertThat(rowOf(f).reminder.reason).isEqualTo("recipient_invalid")
        assertThat(counter(f.userId)).isZero()
    }

    @Test
    fun `요청·내용 탓 거절은 지표를 올리고 던져 예약과 함께 롤백한다`() {
        flags(produce = true, consume = true)
        val f = paused()
        val row = queueOne(f)
        val rejected = Metrics.globalRegistry.counter(
            MeetingFollowupMetrics.MAIL_REJECTED,
            "kind",
            "PAUSED_MEETING_REMINDER",
            "reason",
            MeetingFollowupMetrics.REJECT_REQUEST_OR_CONTENT,
        )
        val before = rejected.count()
        sender.failNextSend(EmailRejectedException("MessageRejected", byRecipient = false))

        assertThatThrownBy { send(command(row.id, f, requireNotNull(row.reminder.queuedAt))) }
            .isInstanceOf(EmailRejectedException::class.java)

        assertThat(rejected.count() - before).isEqualTo(1.0)
        assertThat(counter(f.userId)).isZero()
        val after = rowOf(f)
        assertThat(after.reminder.status.name).isEqualTo("PENDING")
        assertThat(after.reminder.queuedAt).isEqualTo(row.reminder.queuedAt)
    }

    @Test
    fun `두 인스턴스가 동시에 예약해도 하루 상한을 넘지 않는다`() {
        val userId = fixtures.user().id!!
        val day = LocalDate.of(2026, 10, 22)
        fillCap(userId, live.dailyMailCap - 1)
        val firstReserved = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)

        val first = pool.submit<Boolean> {
            transactionTemplate.execute {
                cap.reserve(userId, PausedMeetingFollowupHandler.CAP_GROUP, day, live.dailyMailCap).also {
                    firstReserved.countDown()
                    Thread.sleep(300)
                }
            }
        }
        firstReserved.await(5, TimeUnit.SECONDS)
        val second = pool.submit<Boolean> {
            transactionTemplate.execute {
                cap.reserve(userId, PausedMeetingFollowupHandler.CAP_GROUP, day, live.dailyMailCap)
            }
        }

        assertThat(listOf(first.get(), second.get())).containsExactlyInAnyOrder(true, false)
        assertThat(counter(userId)).isEqualTo(live.dailyMailCap)
        pool.shutdown()
    }

    @Test
    fun `리마인더가 마감되고 기한이 지난 예고 회의를 종료하고 안내 단계를 연다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.minusSeconds(60))

        assertThat(autoEnd(live)()).isEqualTo(1)

        assertThat(requireNotNull(notes.findById(f.noteId)).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val after = rowOf(f)
        assertThat(after.autoEndStatus.name).isEqualTo("ENDED")
        assertThat(after.notice?.status?.name).isEqualTo("PENDING")
        val info = handler(live).noteAutoEnd(note(f), f.workspaceId)
        assertThat(info?.endedBy).isEqualTo(MeetingEndedBy.SYSTEM)
        assertThat(info?.reason).isEqualTo(MeetingEndReason.PAUSE_TIMEOUT)
        assertThat(info?.pausedBusinessDays).isEqualTo(BusinessDays.between(pausedAt, after.autoEndedAt!!))
        // 녹음 재개는 사람이 끝낸 회의와 다른 거절로 알린다 (APP-1328)
        assertThatThrownBy { startSession(StartTranscriptionSessionCommand(f.userId, f.noteId, null)) }
            .isInstanceOf(MeetingAutoEndedException::class.java)
    }

    @Test
    fun `리마인더가 이월 중이거나 예고하지 않은 행은 기한이 지나도 종료하지 않는다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val carried = paused()
        jdbc.update(
            "update paused_meeting_followups set auto_end_due_at = ?, base_auto_end_due_at = ? where note_id = ?",
            ts(now.minusSeconds(60)),
            ts(now.minusSeconds(60)),
            carried.noteId,
        )
        val unannounced = paused()
        settledReminder(unannounced, announced = false, due = now.minusSeconds(60))

        assertThat(autoEnd(live)()).isZero()

        listOf(carried, unannounced).forEach {
            assertThat(requireNotNull(notes.findById(it.noteId)).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        }
    }

    @Test
    fun `최근 세션이 있으면 기한을 한 번만 미루고 줄이지 않는다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.minusSeconds(60))
        // 재개를 눌렀지만 녹음이 시작되지 않고 READY 가 만료됐다
        val retry = sessions.save(TranscriptionSession.create(f.noteId, f.userId, now.minusSeconds(3_000)))
        sessions.save(retry.apply { interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) })
        val createdAt = now.minus(Duration.ofHours(1))
        jdbc.update("update transcription_sessions set created_at = ? where id = ?", ts(createdAt), retry.id)

        assertThat(autoEnd(live)()).isZero()
        val graced = rowOf(f)
        assertThat(graced.autoEndGraceAt).isEqualTo(createdAt.plus(live.autoEndGrace))
        assertThat(graced.autoEndDueAt).isEqualTo(graced.autoEndGraceAt)

        // 미룬 기한이 지나면 완충을 다시 쓰지 않고 종료한다
        assertThat(autoEnd(live, at = graced.autoEndDueAt.plusSeconds(60))()).isEqualTo(1)
        assertThat(rowOf(f).autoEndGraceAt).isEqualTo(graced.autoEndGraceAt)
    }

    @Test
    fun `분석 요청자를 풀 수 없으면 종료하지 않고 사유를 남긴다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.minusSeconds(60))
        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(f.workspaceId, f.userId)))

        assertThat(autoEnd(live)()).isZero()

        assertThat(rowOf(f).autoEndReason).isEqualTo("no_analysis_requester")
        assertThat(requireNotNull(notes.findById(f.noteId)).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
    }

    @Test
    fun `자동 종료 실행 플래그만 꺼도 종료는 멈추고 리마인더는 나간다`() {
        flags(produce = true, consume = true, autoEnd = false)
        val due = paused()
        settledReminder(due, announced = true, due = now.minusSeconds(60))
        val fresh = paused()
        val row = queueOne(fresh)

        assertThat(autoEnd(live)()).isZero()
        send(command(row.id, fresh, requireNotNull(row.reminder.queuedAt)))

        assertThat(requireNotNull(notes.findById(due.noteId)).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(sender.sent).hasSize(1)
    }

    @Test
    fun `안내 메일은 리마인더와 하루 상한을 함께 세고 건너뛰어도 종료는 그대로다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.minusSeconds(60))
        autoEnd(live)()
        fillCap(f.userId, live.dailyMailCap)

        queue(live)()
        val noticeRow = rowOf(f)
        send(command(noticeRow.id, f, requireNotNull(noticeRow.notice?.queuedAt), FollowupMail.NOTICE))

        assertThat(sender.sent).isEmpty()
        assertThat(rowOf(f).notice?.reason).isNull()
        assertThat(rowOf(f).notice?.nextAttemptAt).isEqualTo(kst("2026-10-23T10:00"))

        // 이튿날 리마인더 항목을 끄면(수신거부 링크가 끄는 것과 같은 값) 안내도 건너뛰고, 노트는 종료된 그대로다
        settings.savePreference(
            f.userId,
            com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER,
            com.heymoa.notification.domain.NotificationChannel.EMAIL,
            false,
        )
        queue(live, at = kst("2026-10-23T10:00"))()
        assertThat(rowOf(f).notice?.reason).isEqualTo("muted")
        assertThat(requireNotNull(notes.findById(f.noteId)).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    @Test
    fun `자동 종료 안내를 보낸다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.minusSeconds(60))
        autoEnd(live)()
        queue(live)()
        val row = rowOf(f)

        send(command(row.id, f, requireNotNull(row.notice?.queuedAt), FollowupMail.NOTICE))

        val email = sender.sent.single() as MeetingAutoEndNoticeEmail
        assertThat(email.businessDays).isEqualTo(live.autoEndBusinessDays)
        assertThat(rowOf(f).notice?.status?.name).isEqualTo("SENT")
    }

    @Test
    fun `노트 응답은 예고된 중지 중 회의에만 예정 시각을 내고 기능을 끄거나 시험 모드면 비운다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        settledReminder(f, announced = true, due = now.plus(Duration.ofDays(1)))
        val noRow = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)

        assertThat(
            handler(live).noteAutoEnd(note(f), f.workspaceId)?.scheduledAt,
        ).isEqualTo(now.plus(Duration.ofDays(1)))
        assertThat(handler(live).noteAutoEnd(note(noRow), noRow.workspaceId)).isNull()
        assertThat(handler(live.copy(dryRun = true)).noteAutoEnd(note(f), f.workspaceId)).isNull()
        assertThat(handler(live.copy(workspaces = setOf("0000000000000"))).noteAutoEnd(note(f), f.workspaceId)).isNull()
        flags(produce = true, consume = true, autoEnd = false)
        assertThat(handler(live).noteAutoEnd(note(f), f.workspaceId)).isNull()
    }

    @Test
    fun `수신거부 화면의 자동 종료 실행 여부는 실행 플래그와 시험 모드를 함께 본다`() {
        flags(autoEnd = true)
        assertThat(FollowupFlagsHandler(followups, live).isActive()).isTrue()
        assertThat(FollowupFlagsHandler(followups, live.copy(dryRun = true)).isActive()).isFalse()
        flags(autoEnd = false)
        assertThat(FollowupFlagsHandler(followups, live).isActive()).isFalse()
    }

    @Test
    fun `노트 상세는 중지 시각을 싣고 후속 행이 없거나 예고하지 않았으면 자동 종료 정보를 비운다`() {
        val f = paused()

        val result = getNote(f.userId, f.noteId)

        assertThat(result.pausedAt).isEqualTo(pausedAt)
        assertThat(result.autoEnd).isNull()
        val fresh = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        assertThat(getNote(fresh.userId, fresh.noteId).pausedAt).isNull()
    }

    /**
     * 자동 종료는 노트 → 후속 행, 삭제는 프로젝트 → 노트 순서로 잠급니다. 둘이 같은 노트를 동시에 치면 한쪽이 기다렸다
     * 이어 가야 하고, 어느 쪽이 먼저든 노트와 후속 행이 함께 사라져야 합니다. 경합 순서가 매번 달라 몇 바퀴 돌립니다.
     */
    @Test
    fun `자동 종료와 노트 삭제가 동시에 일어나도 삭제는 성공하고 후속 행이 남지 않는다`() {
        flags(produce = true, consume = true, autoEnd = true)
        repeat(RACE_ROUNDS) {
            val f = paused()
            settledReminder(f, announced = true, due = now.minusSeconds(60))
            val autoEnder = autoEnd(live)

            val (ended, deleted) = runConcurrently({ autoEnder() }, { deleteNote(f.userId, f.noteId) })

            assertThat(deleted.isSuccess).isTrue()
            assertThat(ended.isSuccess).isTrue()
            assertThat(notes.findById(f.noteId)).isNull()
            assertThat(followupCount(f.noteId)).isZero()
        }
    }

    @Test
    fun `리마인더를 큐에 실은 뒤 노트가 지워지면 메일을 보내지 않고 건너뛴다`() {
        flags(produce = true, consume = true, autoEnd = true)
        val f = paused()
        val row = queueOne(f)

        deleteNote(f.userId, f.noteId)

        LogCapture(SendPausedMeetingMailService::class).use { log ->
            send(command(row.id, f, requireNotNull(row.reminder.queuedAt)))

            assertThat(log.lines("중지 회의 메일 발송 건너뜀", Level.INFO)).singleElement().asString()
                .contains("reason=already_handled")
        }
        assertThat(sender.sent).isEmpty()
        assertThat(followupCount(f.noteId)).isZero()
    }

    private fun followupCount(noteId: String): Int = requireNotNull(
        jdbc.queryForObject("select count(*) from paused_meeting_followups where note_id = ?", Int::class.java, noteId),
    )

    private fun handler(props: MeetingFollowupProperties) = PausedMeetingFollowupHandler(
        notes,
        followups,
        projects,
        users,
        members,
        settings,
        requesters,
        FollowupFlagsHandler(followups, props),
        props,
        metrics,
        productEvents,
        TestTraffic.NONE,
    )

    private fun queue(props: MeetingFollowupProperties, at: Instant = now) = QueuePausedMeetingMailsService(
        followups,
        handler(props),
        FollowupFlagsHandler(followups, props),
        RecordingOutbox(queued) { outboxFailing },
        props,
        metrics,
        transactionTemplate,
        Clock.fixed(at, SERVICE_ZONE),
    )

    private fun autoEnd(
        props: MeetingFollowupProperties,
        at: Instant = now,
        end: EndMeetingHandler = endMeetingHandler,
    ) = AutoEndPausedMeetingService(
        followups,
        handler(props),
        FollowupFlagsHandler(followups, props),
        requesters,
        end,
        props,
        metrics,
        productEvents,
        transactionTemplate,
        Clock.fixed(at, SERVICE_ZONE),
    )

    /** 서비스는 `@Transactional` 이지만 직접 만들어 프록시가 없다. 운영과 같이 트랜잭션 하나로 감싼다. */
    private fun send(
        command: SendPausedMeetingMailCommand,
        props: MeetingFollowupProperties = live,
        at: Instant = now,
    ) {
        val service = SendPausedMeetingMailService(
            handler(props),
            followups,
            FollowupFlagsHandler(followups, props),
            cap,
            unsubscribe,
            workspaces,
            sender,
            props,
            metrics,
            mailMetrics,
            productEvents,
            web,
            Clock.fixed(at, SERVICE_ZONE),
        )
        transactionTemplate.executeWithoutResult { service(command) }
    }

    private fun command(
        followupId: String,
        f: MemberWithNote,
        queuedAt: Instant,
        kind: FollowupMail = FollowupMail.REMINDER,
    ) = SendPausedMeetingMailCommand(kind, followupId, f.noteId, queuedAt)

    private fun queueOne(f: MemberWithNote): com.heymoa.note.domain.PausedMeetingFollowup {
        queue(live)()
        return rowOf(f).also { assertThat(it.reminder.queuedAt).isNotNull() }
    }

    /** 녹음을 한 번 하고 [at] 에 중지한 노트와 그 후속 행. 기한은 스캔과 같은 계산이다. */
    private fun paused(user: com.heymoa.user.domain.User? = null, at: Instant = pausedAt): MemberWithNote {
        val f = if (user ==
            null
        ) {
            fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        } else {
            fixtures.memberWithNote(user = user)
        }
        val sessionId = record(f, at)
        followups.insertIfAbsent(
            com.heymoa.note.application.dto.NewPausedMeetingFollowup(
                noteId = f.noteId,
                pauseSessionId = sessionId,
                pausedAt = at,
                recipientUserId = f.userId,
                reminderDueAt = BusinessDays.plus(at, live.reminderBusinessDays),
                baseAutoEndDueAt = BusinessDays.plus(at, live.autoEndBusinessDays),
            ),
            at,
        )
        return f
    }

    private fun record(f: MemberWithNote, at: Instant): String {
        notes.save(note(f).apply { startMeetingBy(f.userId) })
        val startedAt = at.minus(Duration.ofMinutes(10))
        val session = sessions.save(
            TranscriptionSession.create(f.noteId, f.userId, startedAt.plusSeconds(60))
                .apply { activate(startedAt, 0, 16_000, 1) },
        )
        val sessionId = requireNotNull(session.id)
        segments.save(TranscriptSegment.create(sessionId, f.noteId, segments.nextSequence(f.noteId), "발언", 0, 500))
        sessions.save(session.apply { complete(at) })
        // 감사 시각은 벽시계라 고정한 검사 시각과 어긋난다. 완충 판정이 읽으므로 녹음 시작 무렵으로 맞춘다
        jdbc.update("update transcription_sessions set created_at = ? where id = ?", ts(startedAt), sessionId)
        notes.save(note(f).apply { pauseMeeting() })
        return sessionId
    }

    /** 리마인더를 [announced] 로 마감해 둔다. 자동 종료 기한은 [due] 다. */
    private fun settledReminder(f: MemberWithNote, announced: Boolean, due: Instant) {
        jdbc.update(
            """
                update paused_meeting_followups set reminder_status = 'SENT', reminder_settled_at = ?,
                    auto_end_announced = ?, auto_end_due_at = ?,
                    base_auto_end_due_at = least(base_auto_end_due_at, ?),
                    auto_end_status = case when ? then 'PENDING' else 'SKIPPED' end,
                    auto_end_reason = case when ? then null else 'not_announced' end
                where note_id = ?
            """.trimIndent(),
            ts(now.minus(Duration.ofDays(1))),
            announced,
            ts(due),
            ts(due),
            announced,
            announced,
            f.noteId,
        )
    }

    private fun flags(produce: Boolean = false, consume: Boolean = false, autoEnd: Boolean = false) {
        mapOf("reminder_produce" to produce, "reminder_consume" to consume, "auto_end_execute" to autoEnd)
            .forEach { (key, enabled) ->
                jdbc.update(
                    """
                        insert into followup_operational_flags (flag_key, enabled, updated_at) values (?, ?, now())
                        on conflict (flag_key) do update set enabled = excluded.enabled, updated_at = excluded.updated_at
                    """.trimIndent(),
                    key,
                    enabled,
                )
            }
    }

    private fun fillCap(userId: String, count: Int) {
        jdbc.update(
            "insert into user_mail_daily_counters (user_id, cap_group, day, sent_count, updated_at) values (?, ?, ?, ?, now())",
            userId,
            PausedMeetingFollowupHandler.CAP_GROUP,
            LocalDate.of(2026, 10, 22),
            count,
        )
    }

    private fun counter(userId: String): Int = jdbc.queryForList(
        "select sent_count from user_mail_daily_counters where user_id = ? and day = ?",
        Int::class.java,
        userId,
        LocalDate.of(2026, 10, 22),
    ).singleOrNull() ?: 0

    private fun rowOf(f: MemberWithNote) = requireNotNull(followups.findLatestByNoteId(f.noteId))

    private fun note(f: MemberWithNote) = requireNotNull(notes.findById(f.noteId))

    private fun ts(at: Instant) = java.sql.Timestamp.from(at)

    private fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(SERVICE_ZONE).toInstant()

    private companion object {
        const val EVENT_ID_BASE = 7_000L
        const val RACE_ROUNDS = 5
    }

    /**
     * 저장만 기록하고 일련 번호를 붙여 돌려준다. 실제 저장소는 커밋 직후 발행을 걸어 소비자 빈이 행을 건드린다.
     * [failing] 이 참이면 저장에서 던져 그 행의 트랜잭션을 롤백한다.
     */
    private class RecordingOutbox(private val saved: MutableList<OutboxEvent>, private val failing: () -> Boolean) :
        OutboxEventRepository {
        override fun save(event: OutboxEvent): OutboxEvent {
            check(!failing()) { "아웃박스 저장 실패" }
            saved += event
            return OutboxEvent.restore(
                EVENT_ID_BASE + saved.size,
                event.eventType,
                event.groupKey,
                event.aggregateId,
                event.payload,
                event.status,
                event.retryCount,
                event.lastError,
                event.nextAttemptAt,
                event.publishedAt,
                Instant.EPOCH,
                Instant.EPOCH,
            )
        }

        override fun claimPending(now: Instant, limit: Int) = emptyList<OutboxEvent>()

        override fun claimPendingById(id: Long, now: Instant): OutboxEvent? = null

        override fun findOldestOverdueSince(now: Instant): Instant? = null

        override fun countFailedByEventType() = emptyMap<String, Long>()
    }
}
