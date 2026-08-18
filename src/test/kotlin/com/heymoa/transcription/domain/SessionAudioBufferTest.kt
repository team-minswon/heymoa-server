package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

class SessionAudioBufferTest :
    DescribeSpec({
        val startedAt = Instant.parse("2026-08-18T10:00:00Z")
        val bytesPerSecond = CaptureContract.SAMPLE_RATE * CaptureContract.BYTES_PER_SAMPLE

        fun buffer(
            limitBytes: Long = 5L * 1024 * 1024,
            flushInterval: Duration = Duration.ofSeconds(30),
            jumpSamples: Long = 3_200,
        ) = SessionAudioBuffer(limitBytes, flushInterval, jumpSamples)

        describe("오디오 버퍼는") {
            it("간격이 지나기 전에는 아무것도 내지 않는다") {
                val buf = buffer()

                buf.append(0, 0, ByteArray(3_200), startedAt).ready.shouldBeNull()
                buf.append(1, 1_600, ByteArray(3_200), startedAt.plusSeconds(29)).ready.shouldBeNull()
            }

            it("간격이 지나면 모은 바이트를 이어 붙여 낸다") {
                val buf = buffer()
                buf.append(0, 0, ByteArray(3_200), startedAt)

                val result = buf.append(1, 1_600, ByteArray(3_200), startedAt.plusSeconds(30))

                val stored = checkNotNull(result.ready)
                stored.audio.size shouldBe 6_400
                stored.captureStartSamples shouldBe 0
                stored.firstChunkSeq shouldBe 0
                stored.lastChunkSeq shouldBe 1
            }

            // 오브젝트 하나가 공백을 품으면 「그대로 들었을 때 소리가 튄다」가 되고,
            // bytes ÷ 2 가 그 오브젝트의 길이라는 전제가 깨진다.
            it("캡처가 뛰면 그 조각을 넣기 전에 자른다") {
                val buf = buffer()
                buf.append(0, 0, ByteArray(3_200), startedAt)

                val result = buf.append(1, 1_600 + 16_000, ByteArray(3_200), startedAt.plusSeconds(1))

                val cut = checkNotNull(result.ready)
                cut.audio.size shouldBe 3_200
                cut.lastChunkSeq shouldBe 0
                // 점프한 조각은 새 오브젝트의 첫 조각이 된다
                checkNotNull(buf.drain()).captureStartSamples shouldBe 1_600 + 16_000
            }

            it("임계보다 작은 흔들림으로는 안 자른다") {
                val buf = buffer(jumpSamples = 3_200)
                buf.append(0, 0, ByteArray(3_200), startedAt)

                buf.append(1, 1_600 + 3_199, ByteArray(3_200), startedAt.plusSeconds(1)).ready.shouldBeNull()
            }

            it("상한을 넘으면 앞에서부터 버리고 남은 것은 여전히 연속이다") {
                val buf = buffer(limitBytes = 6_400)
                buf.append(0, 0, ByteArray(3_200), startedAt)
                buf.append(1, 1_600, ByteArray(3_200), startedAt)

                val result = buf.append(2, 3_200, ByteArray(3_200), startedAt)

                result.droppedChunks shouldBe 1
                val rest = checkNotNull(buf.drain())
                rest.firstChunkSeq shouldBe 1
                rest.captureStartSamples shouldBe 1_600
                rest.audio.size shouldBe 6_400
            }

            it("빈 버퍼를 강제로 내면 아무것도 안 나온다") {
                buffer().drain().shouldBeNull()
            }

            // 간격은 조각을 **넣은 뒤에** 본다. 그래서 오브젝트는 30초를 조각 하나만큼 넘는다 —
            // 넣기 전에 보면 경계에 걸친 조각이 다음 오브젝트로 밀려 오브젝트가 잘게 쪼개진다.
            it("1초 조각이 30초를 넘기는 순간 한 오브젝트로 나온다") {
                val buf = buffer()
                var ready: SessionAudioBuffer.PendingObject? = null
                repeat(31) { index ->
                    val result = buf.append(
                        index,
                        index.toLong() * CaptureContract.SAMPLE_RATE,
                        ByteArray(bytesPerSecond),
                        startedAt.plusSeconds(index.toLong()),
                    )
                    if (result.ready != null) ready = result.ready
                }

                checkNotNull(ready).audio.size shouldBe bytesPerSecond * 31
            }
        }
    })
