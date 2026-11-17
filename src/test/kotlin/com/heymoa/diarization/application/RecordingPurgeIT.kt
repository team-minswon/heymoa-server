package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationApiResult
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutboxEvent
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.infra.DiarizationProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.mockserver.MockServers
import com.heymoa.workspace.domain.WorkspaceMemberRole
import jakarta.persistence.EntityManager
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration

/**
 * 화자 분리가 결과(성공·실패)를 받는 종결 전이마다 그 회의의 녹음 삭제 의도가 같은 트랜잭션에 **한 번** 쓰이고, 디스패처가 녹음 접두어만
 * 지우는지 본다 (APP-1374). 녹음 삭제는 웹훅 본문이 아니라 잡 행의 종결에 묶여 있어 중복 웹훅·늦은 실패·노트 삭제와 겹쳐도 한 번이다.
 */
class RecordingPurgeIT(
    private val receive: ReceiveDiarizationResultHandler,
    private val state: DiarizationJobStateHandler,
    private val recover: RecoverStaleDiarizationJobsService,
    private val createJob: CreateDiarizationJobOnMeetingEnd,
    private val jobs: DiarizationJobRepository,
    private val notes: NoteRepository,
    private val deleteNote: DeleteNoteService,
    private val outbox: OutboxEventStore,
    private val fixtures: Fixtures,
    private val properties: DiarizationProperties,
    private val clock: Clock,
    private val transactionManager: PlatformTransactionManager,
    private val entityManager: EntityManager,
) : AbstractIntegrationTest() {
    private fun submitted(
        providerJobId: String,
        noteId: String = requireNotNull(fixtures.noteOnly().id),
    ): DiarizationJob =
        jobs.save(DiarizationJob.create(noteId).apply { recordSubmitted(providerJobId, clock.instant()) })

    private fun succeeded(providerJobId: String) =
        DiarizationApiResult(providerJobId, "succeeded", DiarizationApiResult.Output(emptyList()))

    private fun purges(noteId: String): List<OutboxEvent> = outbox.findAll().filter {
        it.aggregateId == noteId && it.eventType == DiarizationOutboxEvent.NOTE_RECORDING_PURGE.name
    }

    /** 즉시 하나, lease 만료 뒤 하나. 둘 다 그 잡을 가리킨다. */
    private fun assertConcludedOnce(job: DiarizationJob) {
        val rows = purges(job.noteId)
        assertThat(rows).hasSize(2)
        assertThat(rows).allSatisfy {
            assertThat(it.payload["jobId"]).isEqualTo(job.id)
            assertThat(it.payload["cause"]).isEqualTo("concluded")
        }
        val (now, later) = rows.sortedBy { it.nextAttemptAt }
        assertThat(
            Duration.between(now.nextAttemptAt, later.nextAttemptAt),
        ).isGreaterThanOrEqualTo(properties.leaseDuration)
    }

    /** 노트 하나의 녹음·공유 PDF 와 남의 노트 녹음을 담은 S3 흉내. */
    private class Bucket(noteId: String) : AudioObjectStore {
        val recording = listOf(
            "notes/$noteId/sessions/s1/0-0.pcm",
            "notes/$noteId/sessions/s2/0-0.pcm",
            "notes/$noteId/merged/j.flac",
        )
        val kept = listOf(
            "share-mails/$noteId/old.pdf",
            "share-mails/0HZX2K7M9Q4AB.pdf",
            "notes/0HZX2K7M9Q4AC/sessions/s/0-0.pcm",
            "notes/warmup/probe",
        )
        val objects = (recording + kept).toSortedSet()
        override val enabled = true

        override fun put(key: String, audio: ByteArray, checksum: String, metadata: Map<String, String>) =
            throw UnsupportedOperationException()

        override fun list(prefix: String) = objects.filter {
            it.startsWith(prefix)
        }.map { AudioObjectStore.Listed(it, 2) }

        override fun metadata(key: String): Map<String, String>? = null

        override fun delete(keys: List<String>) {
            objects.removeAll(keys.toSet())
        }
    }

    /** 쓰인 행을 실제 디스패처로 내보내 녹음 접두어만 비는지 본다. */
    private fun assertDispatchLeavesOnlyNonRecording(noteId: String) {
        val bucket = Bucket(noteId)
        val dispatcher = RecordingPurgeDispatcher(bucket, clock)
        purges(noteId).forEach(dispatcher::dispatch)
        assertThat(bucket.objects).containsExactlyInAnyOrderElementsOf(bucket.kept)
    }

    @Test
    fun `웹훅으로 성공을 받으면 녹음만 지우고 공유 PDF 는 남긴다`() {
        val job = submitted("p-ok")

        assertThat(receive.receive(succeeded("p-ok"), "{}", DiarizationJob.ORIGIN_WEBHOOK)).isTrue()

        assertConcludedOnce(job)
        assertDispatchLeavesOnlyNonRecording(job.noteId)
    }

    @Test
    fun `업체가 실패로 끝내도 녹음을 지운다 - 실패한 잡은 다시 조립하지 않는다`() {
        val job = submitted("p-failed")

        receive.receive(DiarizationApiResult("p-failed", "failed", null), "{}", DiarizationJob.ORIGIN_WEBHOOK)

        assertThat(jobs.findByNoteId(job.noteId)?.outcome).isEqualTo(DiarizationOutcome.FAILED)
        assertConcludedOnce(job)
        assertDispatchLeavesOnlyNonRecording(job.noteId)
    }

    @Test
    fun `웹훅이 새어 폴링 복구로 결과를 받아도 같은 전이로 녹음을 지운다`() {
        val job = jobs.save(
            DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)).apply {
                recordSubmitted("p-poll", clock.instant().minus(Duration.ofHours(2)))
            },
        )
        MockServers.pyannote.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                .setBody("""{"jobId":"p-poll","status":"succeeded","output":{"diarization":[]}}"""),
        )

        recover()

        assertThat(jobs.findByNoteId(job.noteId)?.outcome).isEqualTo(DiarizationOutcome.SUCCEEDED)
        assertConcludedOnce(job)
        assertDispatchLeavesOnlyNonRecording(job.noteId)
    }

    @Test
    fun `폴링 복구가 보존 한도를 넘겨 실패로 마감해도 녹음을 지운다`() {
        val job = jobs.save(
            DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)).apply {
                recordSubmitted("p-expired", clock.instant().minus(Duration.ofHours(30)))
            },
        )

        recover()

        assertConcludedOnce(job)
    }

    @Test
    fun `제출 도중 작업자가 끊겨 실패로 마감한 잡도 녹음을 지운다`() {
        val job = jobs.save(
            DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)).apply {
                startAssembling("assembler-dead", clock.instant().minusSeconds(60))
                recordMerged("notes/x/merged/j.flac", 16_000, false)
                check(beginSubmit("assembler-dead"))
            },
        )

        assertThat(state.failStaleSubmitting(requireNotNull(job.id), clock.instant())).isTrue()
        assertThat(state.failStaleSubmitting(requireNotNull(job.id), clock.instant())).isFalse()

        assertConcludedOnce(job)
    }

    @Test
    fun `제출 도중 종료 인터럽트로 실패 마감하면 녹음을 지우고 제출 전 인터럽트는 지우지 않는다`() {
        val submitting = jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))
        val claimed = requireNotNull(state.claim())
        state.recordMerged(claimed.jobId, claimed.owner, "notes/${claimed.noteId}/merged/j.flac", 16_000)
        state.beginSubmit(claimed.jobId, claimed.owner)

        assertThat(
            state.settleInterruptedAssembly(claimed.jobId, claimed.owner, "종료"),
        ).isEqualTo(DiarizationJob.Interruption.FAILED)
        assertConcludedOnce(submitting)

        val assembling = jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))
        val next = requireNotNull(state.claim())
        assertThat(
            state.settleInterruptedAssembly(next.jobId, next.owner, "종료"),
        ).isEqualTo(DiarizationJob.Interruption.RELEASED)
        assertThat(purges(assembling.noteId)).isEmpty()
    }

    @Test
    fun `조립이 실패로 마감되거나 소리가 없어 성공으로 마감돼도 녹음을 지운다`() {
        val failed = jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))
        val first = requireNotNull(state.claim())
        state.finish(first.jobId, DiarizationOutcome.FAILED, "조립 실패", first.owner)
        assertConcludedOnce(failed)

        val silent = jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))
        val second = requireNotNull(state.claim())
        state.finish(second.jobId, DiarizationOutcome.SUCCEEDED, owner = second.owner)
        assertConcludedOnce(silent)
    }

    @Test
    fun `lease 를 잃은 작업자의 늦은 마감은 녹음 삭제를 더 쓰지 않는다`() {
        val job = jobs.save(DiarizationJob.create(requireNotNull(fixtures.noteOnly().id)))
        val claimed = requireNotNull(state.claim())

        state.finish(claimed.jobId, DiarizationOutcome.FAILED, "늦은 실패", "assembler-other")

        assertThat(purges(job.noteId)).isEmpty()
    }

    @Test
    fun `같은 결과가 동시에 두 번 와도 녹음 삭제는 한 번이다`() {
        val job = submitted("p-dup")

        val results = runConcurrently(
            { receive.receive(succeeded("p-dup"), "{}", DiarizationJob.ORIGIN_WEBHOOK) },
            { receive.receive(succeeded("p-dup"), "{}", DiarizationJob.ORIGIN_POLL) },
        )

        assertThat(results).allSatisfy { assertThat(it.getOrThrow()).isTrue() }
        assertConcludedOnce(job)
    }

    @Test
    fun `결과 수신과 겹친 늦은 실패 마감은 녹음 삭제를 더 쓰지 않는다`() {
        val job = submitted("p-race")

        runConcurrently(
            { receive.receive(succeeded("p-race"), "{}", DiarizationJob.ORIGIN_WEBHOOK) },
            { state.finish(requireNotNull(job.id), DiarizationOutcome.FAILED, "늦은 실패") },
        ).forEach { it.getOrThrow() }

        assertConcludedOnce(job)
    }

    @Test
    fun `노트 삭제가 먼저 커밋되면 뒤에 줄 선 결과 수신은 녹음 삭제를 안 쓴다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        submitted("p-deleted", f.noteId)

        commitBehind(
            transactionManager,
            held = {
                deleteNote(f.userId, f.noteId)
                entityManager.flush()
            },
            blocked = {
                assertThat(receive.receive(succeeded("p-deleted"), "{}", DiarizationJob.ORIGIN_WEBHOOK)).isFalse()
            },
        )

        assertThat(purges(f.noteId)).isEmpty()
        assertThat(
            outbox.findAll().count {
                it.aggregateId == f.noteId &&
                    it.eventType == NoteOutboxEvent.NOTE_AUDIO_PURGE.name
            },
        )
            .isEqualTo(2)
    }

    @Test
    fun `결과 수신이 먼저 커밋되면 뒤에 줄 선 노트 삭제는 그대로 지우고 두 정리가 모두 남는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val job = submitted("p-first", f.noteId)

        commitBehind(
            transactionManager,
            held = { assertThat(receive.receive(succeeded("p-first"), "{}", DiarizationJob.ORIGIN_WEBHOOK)).isTrue() },
            blocked = { deleteNote(f.userId, f.noteId) },
        )

        assertThat(notes.findById(f.noteId)).isNull()
        assertConcludedOnce(job)
    }

    @Test
    fun `결과를 받은 뒤 늦게 봉인된 소리는 바로 지우고 결과 전이면 종결에 맡긴다`() {
        val concluded = submitted("p-late")
        receive.receive(succeeded("p-late"), "{}", DiarizationJob.ORIGIN_WEBHOOK)
        val waiting = submitted("p-waiting")

        TransactionTemplate(transactionManager).executeWithoutResult {
            listOf(concluded, waiting).forEach { job ->
                notes.findByIdForUpdate(job.noteId)?.let {
                    it.markAudioRetained()
                    notes.save(it)
                }
                createJob.on(NoteAudioSealedAfterMeetingEndEvent(job.noteId))
            }
        }

        val late = purges(concluded.noteId).filter { it.payload["cause"] == "late_audio" }
        assertThat(late).singleElement().satisfies({ assertThat(it.payload["jobId"]).isEqualTo(concluded.id) })
        assertThat(purges(waiting.noteId)).isEmpty()
    }

    @Test
    fun `lease 를 잃은 옛 작업자가 종결 뒤 다시 올린 합본은 지연 정리가 지운다`() {
        val job = submitted("p-orphan")
        receive.receive(succeeded("p-orphan"), "{}", DiarizationJob.ORIGIN_WEBHOOK)
        val (immediate, delayed) = purges(job.noteId).sortedBy { it.nextAttemptAt }
        val bucket = Bucket(job.noteId)
        val dispatcher = RecordingPurgeDispatcher(bucket, clock)
        dispatcher.dispatch(immediate)

        bucket.objects += "notes/${job.noteId}/merged/${job.id}.flac"
        dispatcher.dispatch(delayed)

        assertThat(bucket.objects).containsExactlyInAnyOrderElementsOf(bucket.kept)
    }
}
