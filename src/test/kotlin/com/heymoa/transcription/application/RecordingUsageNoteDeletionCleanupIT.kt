package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.billing.application.exception.RecordingQuotaExceededException
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.TranscriptAudioObjectStore
import com.heymoa.support.outbox.OutboxDrain
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

/**
 * 녹음 중이거나 봉인 전인 노트를 지우면 사용량이 안 남고 예약이 새던 구멍(APP-1562)을 실제 PostgreSQL 과 실제 전사·삭제 경로로 본다.
 * 오디오 오브젝트 하나가 800_000 샘플(50초)이다.
 */
class RecordingUsageNoteDeletionCleanupIT(
    private val deleteNote: DeleteNoteService,
    private val deleteWorkspace: DeleteWorkspaceService,
    private val drain: OutboxDrain,
    private val start: StartTranscriptionSessionService,
    private val lifecycle: TranscriptionSessionLifecycleHandler,
    private val usage: RecordingUsagePort,
    private val audioObjects: TranscriptAudioObjectStore,
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `녹음 중인 노트를 지우면 저장된 오디오 길이만큼 사용량을 남기고 예약을 푼다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)

        deleteNote(f.userId, f.noteId)

        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `종료했지만 봉인 전인 노트를 지우면 저장된 오디오 길이만큼 사용량을 남긴다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        assertThat(period(f)).isEqualTo(Usage(used = 0, reserved = 0))

        deleteNote(f.userId, f.noteId)

        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `봉인된 노트를 지워도 사용량은 그대로다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        deleteNote(f.userId, f.noteId)

        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `오디오 없이 READY 인 세션의 노트를 지우면 예약만 푼다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)

        deleteNote(f.userId, f.noteId)

        assertThat(period(f)).isEqualTo(Usage(used = 0, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(0, 0, "RELEASED"))
    }

    @Test
    fun `녹음하고 지우기를 반복하면 Free 한도가 소진돼 다음 시작이 거절된다`() {
        val f = enforcedNote()
        leaveRemaining(f, TWO_MINUTES)

        repeat(3) {
            val note = fixtures.note(f.project)
            val sessionId = startOn(f, note)
            record(f, sessionId, note)
            deleteNote(f.userId, requireNotNull(note.id))
        }

        assertThatThrownBy { startOn(f) }.isInstanceOf(RecordingQuotaExceededException::class.java)
        assertThat(period(f)).isEqualTo(Usage(used = allowance(f) - TWO_MINUTES + 3 * FIFTY_SECONDS, reserved = 0))
    }

    @Test
    fun `워크스페이스 삭제의 노트 걸음도 봉인 전 세션을 정산한다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        // 열린 녹음이 있으면 공간 삭제가 거절되므로 끊긴 채 봉인 전인 세션을 만든다
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

        deleteWorkspace(f.userId, f.workspaceId, f.workspace.name)
        drain()

        assertThat(count("select count(*) from workspaces where id = '${f.workspaceId}'")).isZero()
        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `삭제가 쥔 노트 잠금 뒤에 줄 선 봉인은 세션이 없어 건너뛰고 사용량은 한 번만 남는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)

        commitBehind(
            transactionManager,
            held = { deleteNote(f.userId, f.noteId) },
            blocked = { seal(sessionId, epoch = 1) },
        )

        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `봉인이 쥔 노트 잠금 뒤에 줄 선 삭제는 봉인된 값을 다시 세지 않는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)

        commitBehind(
            transactionManager,
            held = { seal(sessionId, epoch = 1) },
            blocked = { deleteNote(f.userId, f.noteId) },
        )

        assertThat(count("select count(*) from notes where id = '${f.noteId}'")).isZero()
        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `삭제가 커밋된 뒤 도착한 봉인과 재봉인은 예외 없이 아무것도 바꾸지 않는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        deleteNote(f.userId, f.noteId)

        seal(sessionId, epoch = 1)
        lifecycle.resealClosed(sessionId, 0, 499)

        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    @Test
    fun `집행 대상이 아닌 공간의 노트를 지우면 사용량 표를 건드리지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val sessionId = startOn(f)
        record(f, sessionId)

        deleteNote(f.userId, f.noteId)

        assertThat(usage.enforcesProject(f.projectId)).isFalse()
        assertThat(count("select count(*) from billing_usage_sessions")).isZero()
        assertThat(count("select count(*) from billing_usage_periods")).isZero()
        assertThat(count("select count(*) from billing_subscriptions")).isZero()
    }

    // ── 준비 ──────────────────────────────────────────────

    private fun enforcedNote(): MemberWithNote =
        fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { enforced.enforce(it.workspaceId) }

    private fun startOn(f: MemberWithNote, note: Note = f.note): String =
        start(StartTranscriptionSessionCommand(f.userId, requireNotNull(note.id))).session.sessionId

    /** 붙여 ACTIVE·epoch 1 로 만들고 50초짜리 오브젝트를 하나 넣는다. */
    private fun record(f: MemberWithNote, sessionId: String, note: Note = f.note) {
        lifecycle.attach(f.userId, sessionId, null)
        audioObjects.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = "audio/${note.id}/$sessionId/0.pcm",
                bytes = FIFTY_SECONDS * 2,
                checksum = "c",
                firstChunkSeq = 0,
                lastChunkSeq = 499,
                captureStartSamples = 0,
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

    private fun leaveRemaining(f: MemberWithNote, remaining: Long) {
        val target = requireNotNull(usage.prepare(f.workspaceId, clock.instant()))
        jdbc.update(
            "update billing_usage_periods set used_samples = allowance_samples - ? where id = ?",
            remaining,
            target.usagePeriodId,
        )
    }

    // ── 읽기 ──────────────────────────────────────────────

    data class Usage(val used: Long, val reserved: Long)

    data class SessionRow(val counted: Long, val reserved: Long, val status: String)

    private fun period(f: MemberWithNote): Usage = jdbc.query(
        "select p.used_samples, p.reserved_samples from $PERIODS where s.workspace_id = ?",
        { rs, _ -> Usage(rs.getLong(1), rs.getLong(2)) },
        f.workspaceId,
    ).single()

    private fun allowance(f: MemberWithNote): Long = requireNotNull(
        jdbc.queryForObject(
            "select p.allowance_samples from $PERIODS where s.workspace_id = ?",
            Long::class.java,
            f.workspaceId,
        ),
    )

    private fun session(sessionId: String): SessionRow = jdbc.query(
        "select counted_samples, reserved_samples, status from billing_usage_sessions where session_id = ?",
        { rs, _ -> SessionRow(rs.getLong(1), rs.getLong(2), rs.getString(3)) },
        sessionId,
    ).single()

    private fun count(sql: String): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java))

    companion object {
        private const val PERIODS = "billing_usage_periods p join billing_subscriptions s on s.id = p.subscription_id"
        private const val PER_SECOND = 16_000L
        private const val FIFTY_SECONDS = 50 * PER_SECOND
        private const val TWO_MINUTES = 120 * PER_SECOND
    }
}
