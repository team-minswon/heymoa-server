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
class RecordingUsageCloseHandlerIT(
    private val deleteNote: DeleteNoteService,
    private val deleteWorkspace: DeleteWorkspaceService,
    private val drain: OutboxDrain,
    private val start: StartTranscriptionSessionService,
    private val lifecycle: TranscriptionSessionLifecycleHandler,
    private val closeStale: CloseStaleTranscriptionSessionsService,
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
        lifecycle.attach(f.userId, sessionId, null)
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        // 닫힌 뒤 ACK 된 소리의 행이 늦게 들어왔다. 봉인 전이라 재봉인도 없다
        saveObject(f.note, sessionId, objectSeq = 0, epoch = 1)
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
        lifecycle.attach(f.userId, sessionId, null)
        // 열린 녹음이 있으면 공간 삭제가 거절되므로 끊긴 채 봉인 전인 세션을 만들고, 닫힌 뒤 늦게 들어온 행을 둔다
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        saveObject(f.note, sessionId, objectSeq = 0, epoch = 1)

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

    /**
     * codex 리뷰 2회차 7번. stop 의 봉인은 커밋됐는데 완료 전에 죽고, 재부착해 소리를 더 저장한 뒤 다시 죽었다. 봉인값이 있어 워치독은
     * `sealFromLeftovers` 를 건너뛰지만 사용량은 저장된 오디오를 다시 재어 센다. 봉인값(`audio_samples`)은 녹음 본체의 값이라 그대로다.
     */
    @Test
    fun `봉인 뒤 재부착해 더 저장한 ACTIVE 세션을 워치독이 닫으면 더 저장한 소리까지 사용량에 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        seal(sessionId, epoch = 1)
        lifecycle.attach(f.userId, sessionId, null)
        saveObject(f.note, sessionId, objectSeq = 1, epoch = 2)
        // 두 번째 서버도 죽었다: 리스·조각 시각이 워치독 창 밖이다
        val longAgo = java.sql.Timestamp.from(clock.instant().minusSeconds(3_600))
        jdbc.update(
            "update transcription_sessions set lease_until = ?, last_chunk_at = ?, started_at = ? where id = ?",
            longAgo,
            longAgo,
            longAgo,
            sessionId,
        )

        closeStale()

        assertThat(
            jdbc.queryForObject(
                "select status from transcription_sessions where id = ?",
                String::class.java,
                sessionId,
            ),
        ).isEqualTo("INTERRUPTED")
        assertThat(period(f)).isEqualTo(Usage(used = 2 * FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(2 * FIFTY_SECONDS, 0, "SETTLED"))
        // 발견 사항으로 보고한다: 녹음 본체의 봉인값은 재부착 뒤 소리를 모른다(이 수정의 범위 밖)
        assertThat(
            jdbc.queryForObject(
                "select audio_samples from transcription_sessions where id = ?",
                Long::class.java,
                sessionId,
            ),
        ).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `집행 대상이 아닌 공간의 노트를 지우면 사용량 표를 건드리지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val sessionId = startOn(f)
        record(f, sessionId)

        deleteNote(f.userId, f.noteId)

        assertThat(count("select count(*) from billing_usage_sessions")).isZero()
        assertThat(count("select count(*) from billing_usage_periods")).isZero()
        assertThat(count("select count(*) from billing_subscriptions")).isZero()
    }

    /**
     * codex 리뷰 3회차 5번. 예약이 있던 공간을 집행 목록에서 뺀 뒤 노트를 지우면 예약이 RESERVED 로 남아, 같은 달에 다시 넣으면 그 고아
     * 예약이 한도를 깎았다. 삭제도 봉인과 같은 규칙(목록이 비어 있지 않으면 사용 기록 행이 있는 세션만 정산)을 따른다. 목록이 완전히
     * 비면 SQL 0 이라 예약이 남으므로, 다른 공간 하나를 집행 대상으로 둬 목록을 비우지 않는다.
     */
    @Test
    fun `예약한 뒤 집행 목록에서 빼고 노트를 지우면 예약이 풀리고 저장된 소리만 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        assertThat(session(sessionId).status).isEqualTo("RESERVED")
        enforced.enforce(OTHER_WORKSPACE)
        enforced.release(f.workspaceId)
        try {
            deleteNote(f.userId, f.noteId)
        } finally {
            enforced.release(OTHER_WORKSPACE)
        }

        assertThat(period(f)).isEqualTo(Usage(used = FIFTY_SECONDS, reserved = 0))
        assertThat(session(sessionId)).isEqualTo(SessionRow(FIFTY_SECONDS, 0, "SETTLED"))
    }

    // ── 준비 ──────────────────────────────────────────────

    private fun enforcedNote(): MemberWithNote =
        fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { enforced.enforce(it.workspaceId) }

    private fun startOn(f: MemberWithNote, note: Note = f.note): String =
        start(StartTranscriptionSessionCommand(f.userId, requireNotNull(note.id))).session.sessionId

    /** 붙여 ACTIVE·epoch 1 로 만들고 50초짜리 오브젝트를 하나 넣는다. */
    private fun record(f: MemberWithNote, sessionId: String, note: Note = f.note) {
        lifecycle.attach(f.userId, sessionId, null)
        saveObject(note, sessionId, objectSeq = 0, epoch = 1)
    }

    /** [objectSeq] 번째 50초 오브젝트. 캡처 축에서 앞 오브젝트 바로 뒤에 놓인다. */
    private fun saveObject(note: Note, sessionId: String, objectSeq: Int, epoch: Int) {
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
                epoch = epoch,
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
        private const val OTHER_WORKSPACE = "0OTHERWORKSPC"
    }
}
