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

        fun buffer(flushBytes: Long = 5L * 1024 * 1024, flushInterval: Duration = Duration.ofSeconds(30)) =
            SessionAudioBuffer(flushBytes, flushInterval)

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

            // 브라우저는 조각을 캡처 좌표 그대로 나른다. 한 샘플이라도 어긋나면 그 사이는 실제로 빈 소리다 —
            // 품으면 합본이 구멍 뒤를 그만큼 당겨 화자 라벨이 전사와 어긋난다 (분석/05 원칙 2).
            it("조각 하나만 빠져도 그 자리에서 자른다") {
                listOf(1L, 1_600L, 3_199L).forEach { hole ->
                    val buf = buffer()
                    buf.append(0, 0, ByteArray(3_200), startedAt)

                    val cut = buf.append(1, 1_600 + hole, ByteArray(3_200), startedAt.plusSeconds(1)).ready

                    checkNotNull(cut) { "구멍 ${hole}샘플을 품었습니다" }.lastChunkSeq shouldBe 0
                    checkNotNull(buf.drain()).captureStartSamples shouldBe 1_600 + hole
                }
            }

            // 오브젝트의 [first..last] 는 그 사이 번호를 전부 담는다는 뜻이다. 이어진 끝(ACK·durable)과
            // 에포크 겹침 판정이 그 뜻을 믿는다
            it("번호가 건너뛰면 캡처가 이어져도 자른다") {
                val buf = buffer()
                buf.append(0, 0, ByteArray(3_200), startedAt)

                val cut = buf.append(2, 1_600, ByteArray(3_200), startedAt.plusSeconds(1)).ready

                checkNotNull(cut).lastChunkSeq shouldBe 0
                checkNotNull(buf.drain()).firstChunkSeq shouldBe 2
            }

            it("모은 바이트가 상한에 닿으면 간격 전에도 낸다") {
                val buf = buffer(flushBytes = 6_400)
                buf.append(0, 0, ByteArray(3_200), startedAt).ready.shouldBeNull()

                val ready = checkNotNull(buf.append(1, 1_600, ByteArray(3_200), startedAt).ready)

                ready.audio.size shouldBe 6_400
                ready.lastChunkSeq shouldBe 1
                buf.drain().shouldBeNull()
            }

            // 조각이 끊겨도 5초 안에 올라가야 크래시 유실이 5초에 묶인다. 넣을 때만 보면 마지막 조각이 영영 안 나간다
            it("조각이 안 와도 간격이 지나면 시계만으로 낸다") {
                val buf = buffer(flushInterval = Duration.ofSeconds(5))
                buf.append(0, 0, ByteArray(3_200), startedAt)

                buf.takeIfDue(startedAt.plusSeconds(4)).shouldBeNull()
                checkNotNull(buf.takeIfDue(startedAt.plusSeconds(5))).lastChunkSeq shouldBe 0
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
