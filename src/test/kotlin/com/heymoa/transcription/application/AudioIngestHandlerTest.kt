package com.heymoa.transcription.application

import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import java.security.MessageDigest

/**
 * 소리를 잃는 것은 열화지만 **전사가 멈추는 것은 장애다.** 그래서 이 클래스의 계약은
 * 「S3 가 어떻게 되든 예외를 위로 안 던진다」이고, 그 위에 키 모양 하나가 얹힌다.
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

            override fun put(key: String, audio: ByteArray, checksum: String): AudioObjectStore.PutOutcome {
                keys += key
                this.checksum = checksum
                failure?.let { throw it }
                return outcome
            }
        }

        class FakeRepository(private val failure: RuntimeException? = null) : AudioObjectRepository {
            val saved = mutableListOf<AudioObject>()

            override fun save(audioObject: AudioObject): AudioObject {
                failure?.let { throw it }
                saved += audioObject
                return audioObject
            }

            override fun nextObjectSeq(transcriptionSessionId: String) = 0

            override fun existsByNoteId(noteId: String) = saved.isNotEmpty()

            override fun findAllByNoteIdOrderByCapture(noteId: String) = emptyList<AudioObject>()
        }

        fun handler(store: AudioObjectStore, repository: AudioObjectRepository) =
            AudioIngestHandler(store, repository, mockk<TranscriptionProperties>(), TranscriptionMetrics())

        describe("조각을 적재하면") {
            it("올린 뒤에 행을 남긴다") {
                val store = FakeStore()
                val repository = FakeRepository()

                val saved = handler(store, repository).ingest(noteId, sessionId, 0, pending()).shouldNotBeNull()

                saved.s3Key shouldBe "notes/$noteId/sessions/$sessionId/000000.pcm"
                saved.checksum shouldBe expectedChecksum
                saved.bytes shouldBe 4
                saved.firstChunkSeq shouldBe 3
                saved.lastChunkSeq shouldBe 32
                saved.captureStartSamples shouldBe 16_000
                // 올린 바이트와 남긴 행이 같은 것을 가리키는지 — 다르면 조립이 엉뚱한 것을 읽는다
                store.checksum shouldBe expectedChecksum
            }

            // **S3 나열은 문자열 순서다.** 순번을 그대로 쓰면 `10` 이 `9` 보다 앞에 오고,
            // 접두어로 훑어 조립하는 쪽이 소리를 뒤섞는다
            it("순번을 0 으로 채워 문자열 순서와 숫자 순서를 맞춘다") {
                val store = FakeStore()
                val handler = handler(store, FakeRepository())

                handler.ingest(noteId, sessionId, 9, pending())
                handler.ingest(noteId, sessionId, 10, pending())

                store.keys shouldBe store.keys.sorted()
            }

            it("이미 같은 내용이 있으면 재시도로 보고 행을 남긴다") {
                val repository = FakeRepository()

                handler(FakeStore(AudioObjectStore.PutOutcome.ALREADY_STORED), repository)
                    .ingest(noteId, sessionId, 0, pending())
                    .shouldNotBeNull()

                repository.saved.size shouldBe 1
            }
        }

        describe("적재가 깨지면") {
            // 같은 키에 다른 바이트가 있다. **행을 남기면 조립이 남의 소리를 읽는다** —
            // 잃는 쪽이 낫다
            it("내용이 다른 충돌에는 행을 안 남긴다") {
                val repository = FakeRepository()

                val result = handler(FakeStore(AudioObjectStore.PutOutcome.CONFLICT), repository)
                    .ingest(noteId, sessionId, 0, pending())

                result shouldBe null
                repository.saved.shouldBeEmpty()
            }

            it("S3 가 던져도 삼킨다 - 소리는 잃어도 전사는 안 멈춘다") {
                val repository = FakeRepository()

                val result = handler(FakeStore(failure = IllegalStateException("S3 죽음")), repository)
                    .ingest(noteId, sessionId, 0, pending())

                result shouldBe null
                repository.saved.shouldBeEmpty()
            }

            it("행 저장이 던져도 삼킨다") {
                val result = handler(FakeStore(), FakeRepository(IllegalStateException("DB 죽음")))
                    .ingest(noteId, sessionId, 0, pending())

                result shouldBe null
            }
        }
    })
