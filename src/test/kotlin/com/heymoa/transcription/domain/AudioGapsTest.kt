package com.heymoa.transcription.domain

import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.time.Instant

class AudioGapsTest :
    DescribeSpec({
        val sessionAnchor = Instant.parse("2026-08-18T10:00:00Z")

        fun audioObject(start: Long, samples: Long, firstChunk: Int, lastChunk: Int) = AudioGaps.ObjectView(
            captureStartSamples = start,
            captureEndSamples = start + samples,
            firstChunkSeq = firstChunk,
            lastChunkSeq = lastChunk,
        )

        fun session(
            id: String = "0HZX2K7M9Q4AB",
            noteOffsetMs: Long = 0,
            anchorAt: Instant = sessionAnchor,
            endedAt: Instant? = null,
            objects: List<AudioGaps.ObjectView> = emptyList(),
            lostUntilMs: Long? = null,
        ) = AudioGaps.SessionView(
            id,
            noteOffsetMs,
            CaptureContract.SAMPLE_RATE,
            anchorAt,
            endedAt,
            objects,
            lostUntilMs,
        )

        describe("공백 유도는") {
            it("이어진 오브젝트 사이에는 아무것도 만들지 않는다") {
                val sessions = listOf(
                    session(objects = listOf(audioObject(9_000, 16_000, 0, 9), audioObject(25_000, 16_000, 10, 19))),
                )

                AudioGaps.derive(sessions).shouldBeEmpty()
            }

            // 번호가 유실 판정의 유일한 근거다. 이어져 있는데 위치가 뛰었다면 브라우저가 못 잡은 것이다.
            it("chunk_seq 가 이어지는데 위치가 뛰면 CAPTURE 다") {
                val sessions = listOf(
                    session(
                        objects = listOf(
                            audioObject(9_000, 16_000, 0, 9),
                            audioObject(9_000 + 16_000 + 32_000, 16_000, 10, 19),
                        ),
                    ),
                )

                val gap = AudioGaps.derive(sessions).single()
                gap.kind shouldBe AudioGaps.Kind.CAPTURE
                gap.startedAtMs shouldBe 1_000
                gap.endedAtMs shouldBe 3_000
            }

            // 전사 발화는 세션에 적힌 원점에서 센다. 공백만 남은 첫 오브젝트에서 세면 같은 소리가 두 좌표를 갖는다
            it("세션에 적힌 원점이 있으면 남은 첫 오브젝트가 아니라 그 원점에서 센다") {
                val sessions = listOf(
                    AudioGaps.SessionView(
                        "0HZX2K7M9Q4AB",
                        0,
                        CaptureContract.SAMPLE_RATE,
                        sessionAnchor,
                        null,
                        listOf(
                            audioObject(25_000, 16_000, 10, 19),
                            audioObject(25_000 + 16_000 + 32_000, 16_000, 20, 29),
                        ),
                        recordedOriginSamples = 9_000,
                    ),
                )

                val gap = AudioGaps.derive(sessions).single()
                gap.startedAtMs shouldBe 2_000
                gap.endedAtMs shouldBe 4_000
            }

            it("chunk_seq 에 구멍이 있으면 UPLOAD 다") {
                val sessions = listOf(
                    session(
                        objects = listOf(
                            audioObject(9_000, 16_000, 0, 9),
                            audioObject(9_000 + 16_000 + 32_000, 16_000, 15, 24),
                        ),
                    ),
                )

                AudioGaps.derive(sessions).single().kind shouldBe AudioGaps.Kind.UPLOAD
            }

            // 캡처 축의 원점이 0 이 아니다. 첫 오브젝트 위치를 빼지 않으면 회의 축이 통째로 밀린다.
            it("첫 오브젝트의 캡처 위치를 원점으로 잡는다") {
                val sessions = listOf(
                    session(
                        objects = listOf(audioObject(1_000_000, 16_000, 0, 9), audioObject(1_048_000, 16_000, 10, 19)),
                    ),
                )

                AudioGaps.derive(sessions).single().startedAtMs shouldBe 1_000
            }

            it("세션 사이는 회의 축에서 점이라 두 좌표가 같다") {
                val first = session(id = "0HZX2K7M9Q4AB", endedAt = sessionAnchor.plusSeconds(600))
                val second =
                    session(id = "0HZX2K7M9Q4AC", noteOffsetMs = 600_000, anchorAt = sessionAnchor.plusSeconds(1_200))

                val gap = AudioGaps.derive(listOf(first, second)).single()
                gap.kind shouldBe AudioGaps.Kind.PAUSE
                gap.startedAtMs shouldBe 600_000
                gap.endedAtMs shouldBe 600_000
                gap.startedAt shouldBe sessionAnchor.plusSeconds(600)
                gap.endedAt shouldBe sessionAnchor.plusSeconds(1_200)
            }

            it("같은 입력에 같은 gapId 를 준다") {
                val sessions = listOf(
                    session(
                        objects = listOf(
                            audioObject(9_000, 16_000, 0, 9),
                            audioObject(9_000 + 16_000 + 32_000, 16_000, 10, 19),
                        ),
                    ),
                )

                AudioGaps.derive(sessions).single().gapId shouldBe AudioGaps.derive(sessions).single().gapId
            }

            // D-25. 끊겨 닫힌 세션 뒤는 멈춤이 아니다. 화면이 이 구간을 「받아쓰지 못했어요」로 그린다
            it("버려져 닫힌 세션은 마지막 소리부터 리스가 식은 자리까지를 UPLOAD 로 남긴다") {
                val abandoned = session(
                    id = "0HZX2K7M9Q4AB",
                    endedAt = sessionAnchor.plusSeconds(150),
                    objects = listOf(audioObject(0, 800_000, 0, 499)),
                    lostUntilMs = 90_000,
                )
                val next =
                    session(id = "0HZX2K7M9Q4AC", noteOffsetMs = 90_000, anchorAt = sessionAnchor.plusSeconds(200))

                val gaps = AudioGaps.derive(listOf(abandoned, next))

                val lost = gaps.single { it.kind == AudioGaps.Kind.UPLOAD }
                lost.startedAtMs shouldBe 50_000
                lost.endedAtMs shouldBe 90_000
                lost.startedAt shouldBe sessionAnchor.plusSeconds(50)
                lost.endedAt shouldBe sessionAnchor.plusSeconds(90)
            }

            it("사람이 멈춘 세션 뒤는 지금처럼 PAUSE 점 하나다") {
                val stopped = session(
                    id = "0HZX2K7M9Q4AB",
                    endedAt = sessionAnchor.plusSeconds(50),
                    objects = listOf(audioObject(0, 800_000, 0, 499)),
                )
                val next =
                    session(id = "0HZX2K7M9Q4AC", noteOffsetMs = 50_000, anchorAt = sessionAnchor.plusSeconds(200))

                AudioGaps.derive(listOf(stopped, next)).single().kind shouldBe AudioGaps.Kind.PAUSE
            }

            it("소리를 안 남긴 세션은 공백을 안 만든다") {
                AudioGaps.derive(listOf(session())).shouldBeEmpty()
            }
        }
    })
