package com.heymoa.diarization.application

import com.heymoa.diarization.domain.DiarizationOutboxEvent
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AudioObjectStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private val REQUESTED_AT: Instant = Instant.parse("2026-10-22T00:00:00Z")

/** 목록과 삭제만 흉내 낸다. 한 번에 1,000개를 넘기면 S3 처럼 거절한다. */
private class FakeStore(
    keys: Collection<String>,
    private val failDelete: Boolean = false,
    override val enabled: Boolean = true,
) : AudioObjectStore {
    val objects = keys.toSortedSet()
    val batches = mutableListOf<Int>()

    override fun put(key: String, audio: ByteArray, checksum: String, metadata: Map<String, String>) =
        throw UnsupportedOperationException()

    override fun list(prefix: String) = objects.filter { it.startsWith(prefix) }.map { AudioObjectStore.Listed(it, 1) }

    override fun metadata(key: String): Map<String, String>? = null

    override fun delete(keys: List<String>) {
        if (failDelete) throw IllegalStateException("S3 거절")
        require(keys.size <= 1_000) { "DeleteObjects 는 1,000개까지다: ${keys.size}" }
        batches += keys.size
        objects.removeAll(keys.toSet())
    }
}

private fun purgeEvent() = OutboxEvent.of(
    eventType = DiarizationOutboxEvent.NOTE_RECORDING_PURGE.name,
    aggregateId = NOTE_ID,
    payload = mapOf("jobId" to "J1", "cause" to "concluded", "requestedAt" to REQUESTED_AT.toString()),
    now = REQUESTED_AT,
)

private val CLOCK: Clock = Clock.fixed(REQUESTED_AT.plusSeconds(3), ZoneOffset.UTC)

class RecordingPurgeDispatcherTest :
    DescribeSpec({
        describe("회의 녹음을 정리하면") {
            it("녹음 접두어만 1,000개씩 나눠 지우고 같은 노트의 다른 접두어와 공유 PDF 는 남긴다") {
                val recording = (1..1_500).map { "notes/$NOTE_ID/sessions/s/$it.pcm" } + "notes/$NOTE_ID/merged/j.flac"
                val kept =
                    listOf("notes/$NOTE_ID/other/x", "share-mails/$NOTE_ID/a.pdf", "notes/0HZX2K7M9Q4AC/merged/j.flac")
                val store = FakeStore(recording + kept)

                RecordingPurgeDispatcher(store, CLOCK).dispatch(purgeEvent())

                store.objects shouldBe kept.toSortedSet()
                store.batches.forEach { it shouldBeLessThanOrEqual 1_000 }
            }

            it("지울 것이 없어도 성공한다 — 지연 정리와 재시도가 이 길을 탄다") {
                val store = FakeStore(emptyList())

                RecordingPurgeDispatcher(store, CLOCK).dispatch(purgeEvent())

                store.batches.shouldBeEmpty()
            }

            it("적재를 끈 환경이면 S3 를 안 부른다") {
                val store = FakeStore(listOf("notes/$NOTE_ID/merged/j.flac"), failDelete = true, enabled = false)

                RecordingPurgeDispatcher(store, CLOCK).dispatch(purgeEvent())

                store.objects.size shouldBe 1
            }

            it("S3 가 실패하면 던져서 발행기 재시도에 맡긴다") {
                val store = FakeStore(listOf("notes/$NOTE_ID/merged/j.flac"), failDelete = true)

                shouldThrow<IllegalStateException> { RecordingPurgeDispatcher(store, CLOCK).dispatch(purgeEvent()) }
            }
        }
    })
