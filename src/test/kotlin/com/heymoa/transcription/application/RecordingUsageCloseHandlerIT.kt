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
    fun `녹음 중인 노트를 지우면 저장된 오디오 길이만큼 사용량을 남긴다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)

        deleteNote(f.userId, f.noteId)

        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `종료했지만 봉인 전인 노트를 지우면 저장된 오디오 길이만큼 사용량을 남긴다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        lifecycle.attach(f.userId, sessionId, null)
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        saveObject(f.note, sessionId, objectSeq = 0, epoch = 1)
        assertThat(used(f)).isEqualTo(0)

        deleteNote(f.userId, f.noteId)

        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `봉인된 노트를 지워도 사용량은 그대로다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        seal(sessionId)
        lifecycle.complete(sessionId, 1)

        deleteNote(f.userId, f.noteId)

        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `오디오 없이 READY 인 세션의 노트를 지우면 사용량을 바꾸지 않는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)

        deleteNote(f.userId, f.noteId)

        assertThat(used(f)).isEqualTo(0)
        assertThat(counted(sessionId)).isEqualTo(0)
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
        assertThat(used(f)).isEqualTo(allowance(f) - TWO_MINUTES + 3 * FIFTY_SECONDS)
    }

    @Test
    fun `워크스페이스 삭제의 노트 걸음도 봉인 전 세션을 정산한다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        lifecycle.attach(f.userId, sessionId, null)
        lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)
        saveObject(f.note, sessionId, objectSeq = 0, epoch = 1)

        deleteWorkspace(f.userId, f.workspaceId, f.workspace.name)
        drain()

        assertThat(count("select count(*) from workspaces where id = '${f.workspaceId}'")).isZero()
        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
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

        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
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
        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `삭제가 커밋된 뒤 도착한 봉인과 재봉인은 예외 없이 아무것도 바꾸지 않는다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        deleteNote(f.userId, f.noteId)

        seal(sessionId, epoch = 1)
        lifecycle.resealClosed(sessionId, 0, 499)

        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    @Test
    fun `봉인 뒤 재부착해 더 저장한 ACTIVE 세션을 워치독이 닫으면 더 저장한 소리까지 사용량에 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        seal(sessionId, epoch = 1)
        lifecycle.attach(f.userId, sessionId, null)
        saveObject(f.note, sessionId, objectSeq = 1, epoch = 2)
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
        assertThat(used(f)).isEqualTo(2 * FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(2 * FIFTY_SECONDS)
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

    @Test
    fun `녹음을 시작한 뒤 집행 목록에서 빼고 노트를 지워도 저장된 소리를 센다`() {
        val f = enforcedNote()
        val sessionId = startOn(f)
        record(f, sessionId)
        enforced.enforce(OTHER_WORKSPACE)
        enforced.release(f.workspaceId)
        try {
            deleteNote(f.userId, f.noteId)
        } finally {
            enforced.release(OTHER_WORKSPACE)
        }

        assertThat(used(f)).isEqualTo(FIFTY_SECONDS)
        assertThat(counted(sessionId)).isEqualTo(FIFTY_SECONDS)
    }

    private fun enforcedNote(): MemberWithNote =
        fixtures.memberWithNote(WorkspaceMemberRole.ADMIN).also { enforced.enforce(it.workspaceId) }

    private fun startOn(f: MemberWithNote, note: Note = f.note): String =
        start(StartTranscriptionSessionCommand(f.userId, requireNotNull(note.id))).session.sessionId

    private fun record(f: MemberWithNote, sessionId: String, note: Note = f.note) {
        lifecycle.attach(f.userId, sessionId, null)
        saveObject(note, sessionId, objectSeq = 0, epoch = 1)
    }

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

    private fun used(f: MemberWithNote): Long = jdbc.queryForList(
        "select p.used_samples from $PERIODS where s.workspace_id = ?",
        Long::class.java,
        f.workspaceId,
    ).single()!!

    private fun allowance(f: MemberWithNote): Long = requireNotNull(
        jdbc.queryForObject(
            "select p.allowance_samples from $PERIODS where s.workspace_id = ?",
            Long::class.java,
            f.workspaceId,
        ),
    )

    private fun counted(sessionId: String): Long = jdbc.queryForList(
        "select counted_samples from billing_usage_sessions where session_id = ?",
        Long::class.java,
        sessionId,
    ).single()!!

    private fun count(sql: String): Int = requireNotNull(jdbc.queryForObject(sql, Int::class.java))

    companion object {
        private const val PERIODS = "billing_usage_periods p join billing_subscriptions s on s.id = p.subscription_id"
        private const val PER_SECOND = 16_000L
        private const val FIFTY_SECONDS = 50 * PER_SECOND
        private const val TWO_MINUTES = 120 * PER_SECOND
        private const val OTHER_WORKSPACE = "0OTHERWORKSPC"
    }
}
