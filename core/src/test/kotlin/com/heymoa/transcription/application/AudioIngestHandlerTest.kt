package com.heymoa.transcription.application

import com.heymoa.shared.application.AudioObjectStore
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.SessionAudioBuffer
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.dao.DataIntegrityViolationException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * ACK 의 근거는 S3 하나다. 그래서 이 클래스의 계약은 「S3 에 올라갔는가를 참·거짓으로 답하고 던지지 않는다」와
 * 「DB 가 죽어도 그 답이 안 바뀐다」 둘이다.
 */
class AudioIngestHandlerTest :
    DescribeSpec({
        val noteId = "0HZX2K7M9Q4AF"
        val sessionId = "0HZX2K7M9Q4AC"
        val audio = byteArrayOf(1, 2, 3, 4)

        /** 프로덕션과 같은 방식으로 센 값. 손으로 적은 상수를 두면 그것이 정답인 척한다. */
        val expectedChecksum = MessageDigest.getInstance("SHA-256")
            .digest(audio)
            .joinToString("") { "%02x".format(it) }

        fun pending() = SessionAudioBuffer.PendingObject(
            captureStartSamples = 16_000,
            firstChunkSeq = 3,
            lastChunkSeq = 32,
            audio = audio,
        )

        class FakeStore(
            private val outcome: AudioObjectStore.PutOutcome = AudioObjectStore.PutOutcome.STORED,
            private val failure: RuntimeException? = null,
        ) : AudioObjectStore {
            override val enabled = true
            val keys = mutableListOf<String>()
            var checksum: String? = null

            /** 버킷. 키 → (크기, 메타데이터). S3 처럼 checksum 도 메타데이터에 들어간다. */
            val objects = linkedMapOf<String, Pair<Long, Map<String, String>>>()
            var listFailure: RuntimeException? = null

            override fun put(
                key: String,
                audio: ByteArray,
                checksum: String,
                metadata: Map<String, String>,
            ): AudioObjectStore.PutOutcome {
                keys += key
                this.checksum = checksum
                failure?.let { throw it }
                objects[key] = audio.size.toLong() to metadata + (AudioObjectStore.CHECKSUM_METADATA_KEY to checksum)
                return outcome
            }

            override fun list(prefix: String): List<AudioObjectStore.Listed> {
                listFailure?.let { throw it }
                return objects.filterKeys { it.startsWith(prefix) }.map { (key, value) ->
                    AudioObjectStore.Listed(key, value.first)
                }
            }

            override fun metadata(key: String): Map<String, String>? = objects[key]?.second

            override fun delete(keys: List<String>) = throw UnsupportedOperationException()
        }

        class FakeRepository(var failure: RuntimeException? = null) : AudioObjectRepository {
            val saved = mutableListOf<AudioObject>()
            var saves = 0

            override fun save(audioObject: AudioObject): AudioObject {
                saves++
                failure?.let { throw it }
                saved += audioObject
                return audioObject
            }

            override fun captureOriginSamples(transcriptionSessionId: String) = null

            override fun findAllBySessionId(transcriptionSessionId: String) = saved.toList()

            override fun existsByNoteId(noteId: String) = saved.isNotEmpty()

            override fun findAllByNoteIdOrderByCapture(noteId: String) = saved.toList()
        }

        val sessions = mockk<TranscriptionSessionRepository> {
            every { findNoteIdById(sessionId) } returns noteId
        }

        fun handler(store: AudioObjectStore, repository: AudioObjectRepository) = AudioIngestHandler(
            store,
            repository,
            sessions,
            mockk<TranscriptionSessionLifecycleHandler>(relaxed = true),
            mockk<TranscriptionProperties>(),
            TranscriptionMetrics(),
        )

        describe("오브젝트를 올리면") {
            it("에포크와 첫 조각 번호로 키를 정하고, 행은 뒤에서 남긴다") {
                val store = FakeStore()
                val repository = FakeRepository()
                val handler = handler(store, repository)

                handler.put(noteId, sessionId, 2, pending()) shouldBe true

                store.keys shouldBe listOf("notes/$noteId/sessions/$sessionId/2-3.pcm")
                repository.saved.shouldBeEmpty()

                handler.retryPendingRows()

                val saved = repository.saved.single()
                saved.s3Key shouldBe "notes/$noteId/sessions/$sessionId/2-3.pcm"
                saved.epoch shouldBe 2
                saved.objectSeq shouldBe 3
                saved.checksum shouldBe expectedChecksum
                saved.bytes shouldBe 4
                saved.firstChunkSeq shouldBe 3
                saved.lastChunkSeq shouldBe 32
                saved.captureStartSamples shouldBe 16_000
                // 올린 바이트와 남긴 행이 같은 것을 가리키는지 — 다르면 조립이 엉뚱한 것을 읽는다
                store.checksum shouldBe expectedChecksum
            }

            it("이미 같은 내용이 있으면 재시도로 보고 올린 것으로 친다") {
                val repository = FakeRepository()
                val handler = handler(FakeStore(AudioObjectStore.PutOutcome.ALREADY_STORED), repository)

                handler.put(noteId, sessionId, 0, pending()) shouldBe true
                handler.retryPendingRows()

                repository.saved.size shouldBe 1
            }
        }

        it("행 충돌 뒤 삭제 조회도 실패하면 pending을 잃지 않고 다음 flush에서 다시 저장한다") {
            val repository = FakeRepository(DataIntegrityViolationException("foreign key"))
            val lookup = mockk<TranscriptionSessionRepository> {
                every { findNoteIdById(sessionId) } throws IllegalStateException("database unavailable")
            }
            val handler = AudioIngestHandler(
                FakeStore(),
                repository,
                lookup,
                mockk(relaxed = true),
                mockk(),
                TranscriptionMetrics(),
            )
            handler.put(noteId, sessionId, 0, pending()) shouldBe true
            handler.retryPendingRows()
            repository.failure = null
            handler.retryPendingRows()
            repository.saved.size shouldBe 1
        }

        describe("올리기가 깨지면") {
            // 같은 키에 다른 바이트가 있다. **행을 남기면 조립이 남의 소리를 읽는다** — 잃는 쪽이 낫다
            it("내용이 다른 충돌은 못 올린 것이다") {
                val repository = FakeRepository()
                val handler = handler(FakeStore(AudioObjectStore.PutOutcome.CONFLICT), repository)

                handler.put(noteId, sessionId, 0, pending()) shouldBe false
                handler.retryPendingRows()

                repository.saved.shouldBeEmpty()
            }

            it("S3 가 던지면 못 올린 것이다 - 부르는 쪽이 다시 올린다") {
                val repository = FakeRepository()
                val handler = handler(FakeStore(failure = IllegalStateException("S3 죽음")), repository)

                handler.put(noteId, sessionId, 0, pending()) shouldBe false
                handler.retryPendingRows()

                repository.saved.shouldBeEmpty()
            }
        }

        // ACK 는 S3 만 보고 나간다. 행은 줄에 있다가 남는데, 그 사이 프로세스가 죽으면 줄이 사라진다
        describe("행을 남기기 전에 프로세스가 죽으면") {
            it("S3 에 함께 실은 좌표로 행을 되살린다") {
                val store = FakeStore()
                handler(store, FakeRepository()).put(noteId, sessionId, 2, pending()) shouldBe true
                val repository = FakeRepository()

                handler(store, repository).reconcileSession(sessionId)

                val saved = repository.saved.single()
                saved.transcriptionSessionId shouldBe sessionId
                saved.s3Key shouldBe "notes/$noteId/sessions/$sessionId/2-3.pcm"
                saved.epoch shouldBe 2
                saved.objectSeq shouldBe 3
                saved.firstChunkSeq shouldBe 3
                saved.lastChunkSeq shouldBe 32
                saved.captureStartSamples shouldBe 16_000
                saved.bytes shouldBe 4
                saved.checksum shouldBe expectedChecksum
            }

            it("노트 단위로도 되살린다") {
                val store = FakeStore()
                handler(store, FakeRepository()).put(noteId, sessionId, 2, pending())
                val repository = FakeRepository()

                handler(store, repository).reconcileNote(noteId)

                repository.saved.single().s3Key shouldBe "notes/$noteId/sessions/$sessionId/2-3.pcm"
            }

            it("행이 이미 있는 오브젝트는 다시 남기지 않는다") {
                val store = FakeStore()
                val repository = FakeRepository()
                val handler = handler(store, repository)
                handler.put(noteId, sessionId, 2, pending())
                handler.retryPendingRows()

                handler.reconcileSession(sessionId)

                repository.saves shouldBe 1
            }

            it("S3 목록을 못 읽으면 던지지 않고 넘어간다 - 부르는 쪽은 행만으로 계속한다") {
                val store = FakeStore().apply { listFailure = IllegalStateException("S3 죽음") }

                handler(store, FakeRepository()).reconcileSession(sessionId)
            }
        }

        /**
         * 저장이 느린 저장소. 첫 저장은 두 번째 스레드가 잠금 앞에 서거나 저장에 들어올 때까지 붙잡힌다 — 시간이 아니라
         * 상태로 겹치므로 잠금이 없으면 반드시 두 번 저장한다.
         */
        class SlowRepository(private val failure: RuntimeException? = null) :
            AudioObjectRepository by FakeRepository() {
            val keys: MutableList<String> = Collections.synchronizedList(mutableListOf())
            val entered = CountDownLatch(1)
            val second = AtomicReference<Thread>()

            override fun save(audioObject: AudioObject): AudioObject {
                keys += audioObject.s3Key
                if (keys.size == 1) {
                    entered.countDown()
                    awaitOverlap()
                }
                failure?.let { throw it }
                return audioObject
            }

            private fun awaitOverlap() {
                val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (System.nanoTime() < until) {
                    val other = second.get()
                    if (keys.size > 1 ||
                        (other != null && (other.state == Thread.State.BLOCKED || !other.isAlive))
                    ) {
                        return
                    }
                    Thread.sleep(5)
                }
            }
        }

        fun overlap(handler: AudioIngestHandler, repository: SlowRepository) {
            val first = thread { handler.retryPendingRows() }
            repository.entered.await(5, TimeUnit.SECONDS) shouldBe true
            val second = thread(start = false) { handler.retryPendingRows() }
            repository.second.set(second)
            second.start()
            first.join()
            second.join()
        }

        // 드레인은 세션마다 스레드를 띄우고 각자 줄을 비운다. 줄은 프로세스에 하나다
        describe("여러 스레드가 한꺼번에 줄을 비우면") {
            it("같은 행을 한 번만 남기고, 기다린 쪽은 남긴 뒤의 줄을 본다") {
                val repository = SlowRepository()
                val handler = handler(FakeStore(), repository)
                handler.put(noteId, sessionId, 0, pending())

                overlap(handler, repository)

                repository.keys shouldBe listOf("notes/$noteId/sessions/$sessionId/0-3.pcm")
            }

            // DB 가 죽으면 저장 하나가 연결 대기(5초)를 다 쓴다. 기다린 스레드마다 다시 쓰면 드레인 예산을 줄 서서 넘긴다
            it("기다리는 동안 앞선 스레드가 DB 에 못 닿았으면 다시 두드리지 않는다") {
                val repository = SlowRepository(IllegalStateException("DB 죽음"))
                val handler = handler(FakeStore(), repository)
                handler.put(noteId, sessionId, 0, pending())

                overlap(handler, repository)

                repository.keys.size shouldBe 1
            }

            it("재봉인이 느려도 다른 스레드의 비우기를 막지 않는다") {
                val resealing = CountDownLatch(1)
                val release = CountDownLatch(1)
                val lifecycle = mockk<TranscriptionSessionLifecycleHandler> {
                    every { resealClosed(any(), any(), any()) } answers {
                        resealing.countDown()
                        release.await(5, TimeUnit.SECONDS)
                    }
                }
                val handler = AudioIngestHandler(
                    FakeStore(),
                    FakeRepository(),
                    sessions,
                    lifecycle,
                    mockk(),
                    TranscriptionMetrics(),
                )
                handler.put(noteId, sessionId, 0, pending())
                val first = thread { handler.retryPendingRows() }
                resealing.await(5, TimeUnit.SECONDS) shouldBe true

                val second = thread { handler.retryPendingRows() }
                second.join(2_000)
                val secondReturned = !second.isAlive
                release.countDown()
                first.join()
                second.join()

                secondReturned shouldBe true
            }
        }

        describe("닫힌 세션의 재봉인이 실패하면") {
            it("다음 비우기 때 같은 구간으로 다시 시도하고, 성공하면 더 부르지 않는다") {
                var calls = 0
                val lifecycle = mockk<TranscriptionSessionLifecycleHandler> {
                    every { resealClosed(sessionId, 3, 32) } answers {
                        if (calls++ == 0) throw IllegalStateException("잠금 시간 초과")
                    }
                }
                val handler = AudioIngestHandler(
                    FakeStore(),
                    FakeRepository(),
                    sessions,
                    lifecycle,
                    mockk(),
                    TranscriptionMetrics(),
                )
                handler.put(noteId, sessionId, 0, pending())

                handler.retryPendingRows()
                // 행은 이미 남아 줄이 비었다 — 기억해 둔 실패만 다시 시도한다
                handler.retryPendingRows()
                handler.retryPendingRows()

                verify(exactly = 2) { lifecycle.resealClosed(sessionId, 3, 32) }
                confirmVerified(lifecycle)
            }

            it("다섯 번 연달아 실패하면 그 세션은 더 시도하지 않는다") {
                val lifecycle = mockk<TranscriptionSessionLifecycleHandler> {
                    every { resealClosed(sessionId, 3, 32) } throws IllegalStateException("계속 실패")
                }
                val handler = AudioIngestHandler(
                    FakeStore(),
                    FakeRepository(),
                    sessions,
                    lifecycle,
                    mockk(),
                    TranscriptionMetrics(),
                )
                handler.put(noteId, sessionId, 0, pending())

                repeat(8) { handler.retryPendingRows() }

                verify(exactly = 5) { lifecycle.resealClosed(sessionId, 3, 32) }
                confirmVerified(lifecycle)
            }
        }

        describe("DB 가 안 되면") {
            it("올린 것은 올린 것이다 - 행은 DB 가 돌아온 뒤 남긴다") {
                val repository = FakeRepository(IllegalStateException("DB 죽음"))
                val handler = handler(FakeStore(), repository)

                handler.put(noteId, sessionId, 0, pending()) shouldBe true
                handler.retryPendingRows()
                repository.saved.shouldBeEmpty()

                repository.failure = null
                handler.retryPendingRows()
                handler.retryPendingRows()

                repository.saved.size shouldBe 1
            }

            it("유일 키 위반은 앞선 시도가 이미 남긴 것으로 본다") {
                val repository = FakeRepository(DataIntegrityViolationException("uk_audio_objects_session_epoch_seq"))
                val handler = handler(FakeStore(), repository)

                handler.put(noteId, sessionId, 0, pending())
                handler.retryPendingRows()
                repository.failure = null
                handler.retryPendingRows()

                repository.saved.shouldBeEmpty()
            }
        }
    })
