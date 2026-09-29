package com.heymoa.note.application

import com.heymoa.note.domain.NoteOutboxEvent
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.transcription.application.AudioObjectStore
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

private const val NOTE_ID = "0HZX2K7M9Q4AB"
private val DELETED_AT: Instant = Instant.parse("2026-09-29T00:00:00Z")

/** 목록과 삭제만 흉내 낸다. 한 번에 1,000개를 넘기면 S3 처럼 거절한다. */
private class FakeStore(keys: Collection<String>, private val failDelete: Boolean = false) : AudioObjectStore {
    val objects = keys.toSortedSet()
    val batches = mutableListOf<Int>()
    override val enabled = true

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
    eventType = NoteOutboxEvent.NOTE_AUDIO_PURGE.name,
    aggregateId = NOTE_ID,
    payload = mapOf("deletedAt" to DELETED_AT.toString()),
    now = DELETED_AT,
)

private val CLOCK: Clock = Clock.fixed(DELETED_AT.plusSeconds(30), ZoneOffset.UTC)

class NoteAudioPurgeDispatcherTest :
    DescribeSpec({
        describe("노트 오디오를 정리하면") {
            it("1,000개를 넘는 접두어도 1,000개씩 나눠 전부 지우고 남의 노트는 안 건드린다") {
                val mine = (1..2_501).map { "notes/$NOTE_ID/sessions/s/$it.pcm" } + "notes/$NOTE_ID/merged/j.flac"
                val other = "notes/0HZX2K7M9Q4AC/merged/j.flac"
                val store = FakeStore(mine + other)

                NoteAudioPurgeDispatcher(store, CLOCK).dispatch(purgeEvent())

                store.objects shouldBe sortedSetOf(other)
                store.batches.size shouldBe 3
                store.batches.forEach { it shouldBeLessThanOrEqual 1_000 }
            }

            it("지울 것이 없어도 성공한다 — 두 번째 정리 행과 재시도가 이 길을 탄다") {
                val store = FakeStore(emptyList())

                NoteAudioPurgeDispatcher(store, CLOCK).dispatch(purgeEvent())

                store.batches.shouldBeEmpty()
            }

            it("S3 가 실패하면 던져서 발행기 재시도에 맡긴다") {
                val store = FakeStore(listOf("notes/$NOTE_ID/merged/j.flac"), failDelete = true)

                shouldThrow<IllegalStateException> { NoteAudioPurgeDispatcher(store, CLOCK).dispatch(purgeEvent()) }
            }
        }
    })
