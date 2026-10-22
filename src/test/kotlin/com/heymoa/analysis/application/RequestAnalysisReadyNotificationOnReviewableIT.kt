package com.heymoa.analysis.application

import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TestTsid
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 「검토할 결과가 준비되었습니다」 알림 생성(APP-1342). 분석 변경 이벤트를 커밋하는 트랜잭션에서 직접 낸다. */
class RequestAnalysisReadyNotificationOnReviewableIT(
    private val events: ApplicationEventPublisher,
    private val getNotificationsService: GetNotificationsService,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `생산 플래그가 꺼져 있으면 알림을 만들지 않는다`() {
        val f = reviewable("주간 회의")

        becameReviewable(f)

        assertThat(rows(f)).isZero()
    }

    @Test
    fun `검토 가능이 되면 요청자에게 노트당 한 건만 만들고 사람 이름 없이 표시용 값을 담는다`() {
        produce()
        val f = reviewable("주간 회의")

        becameReviewable(f)
        becameReviewable(f)

        assertThat(rows(f)).isEqualTo(1)
        val item = getNotificationsService(userId(f), withNewTypes = true).items.single()
        assertThat(item.payload).containsOnlyKeys(
            "workspaceId",
            "workspaceName",
            "noteId",
            "noteTitle",
            "autoEnded",
            "pausedBusinessDays",
        )
        assertThat(item.payload).containsEntry("noteTitle", "주간 회의").containsEntry("autoEnded", false)
        // 스키마 표식이 없는 옛 web 번들에는 새 종류가 목록에도 개수에도 나오지 않는다
        val legacy = getNotificationsService(userId(f))
        assertThat(legacy.items).isEmpty()
        assertThat(legacy.unreadCount).isZero()
    }

    @Test
    fun `자동 종료된 노트의 알림은 자동 종료 여부와 중지 영업일 수를 담는다`() {
        produce()
        val f = reviewable("중지된 회의")
        val pausedAt = Instant.parse("2026-10-12T01:00:00Z") // 월요일
        jdbc.update(
            "insert into paused_meeting_followups (id, note_id, pause_session_id, paused_at, reminder_due_at, " +
                "reminder_status, reminder_settled_at, reminder_next_attempt_at, " +
                "base_auto_end_due_at, auto_end_due_at, " +
                "auto_end_announced, auto_end_status, auto_ended_at, created_at, updated_at) " +
                "values (?, ?, ?, ?, ?, 'SENT', ?, ?, ?, ?, true, 'ENDED', ?, now(), now())",
            TestTsid.of("후속 행"),
            noteId(f),
            TestTsid.of("중지 세션"),
            Timestamp.from(pausedAt),
            Timestamp.from(pausedAt.plus(1, ChronoUnit.DAYS)),
            Timestamp.from(pausedAt.plus(1, ChronoUnit.DAYS)),
            Timestamp.from(pausedAt.plus(1, ChronoUnit.DAYS)),
            Timestamp.from(pausedAt.plus(3, ChronoUnit.DAYS)),
            Timestamp.from(pausedAt.plus(3, ChronoUnit.DAYS)),
            Timestamp.from(pausedAt.plus(3, ChronoUnit.DAYS)),
        )

        becameReviewable(f)

        val item = getNotificationsService(userId(f), withNewTypes = true).items.single()
        assertThat(item.payload).containsEntry("autoEnded", true).containsEntry("pausedBusinessDays", 3)
    }

    @Test
    fun `웹 알림을 끈 요청자에게는 만들지 않고 켠 뒤에도 그 사이 분석으로 소급해 만들지 않는다`() {
        produce()
        val f = reviewable("주간 회의")
        jdbc.update(
            "insert into notification_preferences (user_id, type, channel, enabled) " +
                "values (?, 'ANALYSIS_READY', 'WEB', false)",
            userId(f),
        )
        becameReviewable(f)
        jdbc.update("delete from notification_preferences where user_id = ?", userId(f))
        // 나중에 같은 노트의 관계만 다시 받은 콜백 — 요청 A 는 그대로라 이 사건의 원인이 아니다
        jdbc.update(
            "update meeting_analysis_requests set updated_at = ?, settled_at = ? where note_id = ?",
            Timestamp.from(Instant.now().minus(10, ChronoUnit.MINUTES)),
            Timestamp.from(Instant.now().minus(10, ChronoUnit.MINUTES)),
            noteId(f),
        )

        becameReviewable(f)

        assertThat(rows(f)).isZero()
    }

    @Test
    fun `요청자가 워크스페이스를 떠났으면 만들지 않는다`() {
        produce()
        val f = reviewable("주간 회의")
        jdbc.update("delete from workspace_members where user_id = ?", userId(f))

        becameReviewable(f)

        assertThat(rows(f)).isZero()
    }

    @Test
    fun `알림 생성이 실패해도 분석 변경을 낸 트랜잭션은 커밋된다`() {
        produce()
        val f = reviewable("주간 회의")
        jdbc.execute(
            "CREATE OR REPLACE FUNCTION fail_insert() RETURNS trigger AS " +
                "\$\$ BEGIN RAISE EXCEPTION 'insert 거부'; END \$\$ LANGUAGE plpgsql",
        )
        jdbc.execute(
            "CREATE TRIGGER fail_insert_trg BEFORE INSERT ON notifications FOR EACH ROW EXECUTE FUNCTION fail_insert()",
        )
        try {
            tx.executeWithoutResult {
                jdbc.update("update notes set title = '바뀐 제목' where id = ?", noteId(f))
                events.publishEvent(reviewableEvent(f))
            }
        } finally {
            jdbc.execute("DROP TRIGGER fail_insert_trg ON notifications")
            jdbc.execute("DROP FUNCTION fail_insert()")
        }

        val title = jdbc.queryForObject("select title from notes where id = ?", String::class.java, noteId(f))
        assertThat(title).isEqualTo("바뀐 제목")
        assertThat(rows(f)).isZero()
    }

    private data class Reviewable(val note: MemberWithNote, val request: MeetingAnalysisRequest)

    private fun reviewable(title: String): Reviewable {
        val note = fixtures.memberWithNote(title = title)
        val request = fixtures.meetingAnalysis(
            note.note,
            requireNotNull(note.user.id),
            summary = MeetingRegionStatus.SUCCEEDED,
            summaryResult = """{"title":"요약","bullets":[]}""",
        )
        return Reviewable(note, request)
    }

    private fun produce() {
        jdbc.update(
            "insert into followup_operational_flags (flag_key, enabled, updated_at) " +
                "values ('analysis_ready_produce', true, now())",
        )
    }

    private fun becameReviewable(f: Reviewable) = tx.executeWithoutResult { events.publishEvent(reviewableEvent(f)) }

    private fun reviewableEvent(f: Reviewable) = MeetingAnalysisChangedEvent(
        noteId(f),
        Instant.now(),
        MeetingAnalysisFlow(MeetingAnalysisFlowStatus.REVIEWABLE, emptyList()),
    )

    private fun rows(f: Reviewable): Int = requireNotNull(
        jdbc.queryForObject(
            "select count(*) from notifications where type = 'ANALYSIS_READY' and resource_id = ?",
            Int::class.java,
            noteId(f),
        ),
    )

    private fun noteId(f: Reviewable) = requireNotNull(f.note.note.id)

    private fun userId(f: Reviewable) = requireNotNull(f.note.user.id)
}
