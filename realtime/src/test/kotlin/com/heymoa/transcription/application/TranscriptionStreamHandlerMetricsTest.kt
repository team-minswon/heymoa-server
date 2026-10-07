package com.heymoa.transcription.application

import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.AttachedTranscriptionSession
import com.heymoa.transcription.application.dto.ReconnectReason
import com.heymoa.transcription.application.dto.ReconnectReport
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.domain.TranscriptToken
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import io.kotest.matchers.shouldBe
import io.mockk.verify

internal class TranscriptionStreamHandlerMetricsTest :
    TranscriptionStreamHandlerSpec({
        describe("지표는") {
            // SLO 재부착 끊김 ≤3초. 대시보드가 부착 줄의 disconnectedMs 를 regexp 로 뽑던 값이다
            it("다시 붙으면 브라우저가 알린 끊김을 까닭별로 재고 첫 부착은 끊김이 아니라 안 잰다") {
                MeterCapture().use { meters ->
                    fixture().attach(report = ReconnectReport.INITIAL)
                    fixture().attach(report = ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_200, 7))

                    meters.timerCount("transcription.reattach.gap", "reason", "initial") shouldBe 0
                    meters.timerCount("transcription.reattach.gap", "reason", "socket_closed") shouldBe 1
                    meters.timerTotalMs("transcription.reattach.gap", "reason", "socket_closed") shouldBe 1_200.0
                }
            }

            it("다시 붙었는데 끊김을 안 알렸으면 0 으로 재지 않는다") {
                MeterCapture().use { meters ->
                    fixture().attach(report = ReconnectReport(ReconnectReason.SERVER_REATTACH, null, null))

                    meters.timerCount("transcription.reattach.gap", "reason", "server_reattach") shouldBe 0
                }
            }

            // td:44 드레인 재부착은 소켓을 살린 채 옮기라고 해 브라우저가 알린 끊김이 늘 0 이었다. 사용자는 1.0초를 기다렸다 —
            // 새 소켓을 열고 이 서버가 대조·부착을 마쳐 connected 를 낼 때까지다
            it("재부착 체감 시간은 브라우저가 알린 끊김에 이 서버에서 소켓이 열린 뒤 connected 까지를 더한다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val now = clock.instant()
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0, now.minusMillis(800)),
                    )
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_200, 7, now.minusMillis(300)),
                    )

                    meters.timerCount("transcription.reattach.duration", "reason", "server_reattach") shouldBe 1
                    meters.timerTotalMs("transcription.reattach.duration", "reason", "server_reattach") shouldBe 800.0
                    meters.timerTotalMs("transcription.reattach.duration", "reason", "socket_closed") shouldBe 1_500.0
                    meters.timerTotalMs("transcription.reattach.gap", "reason", "server_reattach") shouldBe 0.0
                }
            }

            // 타이머는 첫 기록에서 계열이 태어나 새 태스크의 첫 재부착을 increase() 가 못 센다. SLO 비율은 0 으로 미리 낸 카운터로 본다
            it("재부착 체감 시간이 3초 안이면 SLO 를 지킨 것으로, 넘으면 놓친 것으로 센다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val now = clock.instant()
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0, now.minusMillis(3_000)),
                    )
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 2_000, 0, now.minusMillis(1_001)),
                    )

                    meters.counter(
                        "transcription.reattach.completed",
                        "reason",
                        "server_reattach",
                        "slo",
                        "met",
                    ) shouldBe
                        1.0
                    meters.counter(
                        "transcription.reattach.completed",
                        "reason",
                        "server_reattach",
                        "slo",
                        "missed",
                    ) shouldBe
                        1.0
                }
            }

            it("connected 를 못 보낸 부착은 재부착을 마친 것으로 안 센다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val sink = object : TranscriptionAttachmentSink {
                        override fun emit(event: TranscriptionStreamEvent) {
                            if (event is TranscriptionStreamEvent.Connected) error("소켓이 닫혔다")
                        }

                        override fun close() = Unit
                    }
                    fixture(clock = clock).handler.attach(
                        userId,
                        sessionId,
                        null,
                        null,
                        "socket-1",
                        sink,
                        ReconnectReport(ReconnectReason.SOCKET_CLOSED, 1_000, 0, clock.instant().minusMillis(200)),
                    )

                    meters.timerCount("transcription.reattach.duration", "reason", "socket_closed") shouldBe 0
                    meters.counter("transcription.reattach.completed", "reason", "socket_closed", "slo", "met") shouldBe
                        0.0
                }
            }

            it("첫 부착과 끊김을 안 알린 재부착과 돌려보낸 부착은 재부착 체감 시간을 재지 않는다") {
                MeterCapture().use { meters ->
                    val clock = MutableClock()
                    val opened = clock.instant().minusMillis(500)
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.INITIAL, null, null, opened),
                    )
                    fixture(clock = clock).attach(
                        report = ReconnectReport(ReconnectReason.NO_RECEIVE, null, null, opened),
                    )
                    val draining = fixture(clock = clock)
                    draining.handler.drainAll(drainWithin)
                    draining.attach(report = ReconnectReport(ReconnectReason.SERVER_REATTACH, 0, 0, opened))

                    ReconnectReason.entries.sumOf {
                        meters.timerCount("transcription.reattach.duration", "reason", it.wire)
                    } shouldBe 0
                }
            }

            it("밀린 조각을 업체로 안 보낸 구간을 공백 종류별 밀리초로 센다") {
                MeterCapture().use { meters ->
                    val fixture = fixture()
                    fixture.attach()

                    fixture.frame(0)
                    fixture.frame(2)
                    fixture.frame(1)

                    meters.counter("transcription.gap.duration", "kind", "not_sent") shouldBe 100.0
                }
            }

            it("확정 지연을 발화를 저장할 때 잰다") {
                MeterCapture().use { meters ->
                    val fixture = fixture(attached = AttachedTranscriptionSession(sessionId, noteId, 2, 0, -1, 0))
                    fixture.attach()
                    fixture.frame(0)
                    verify(timeout = 1_000) { fixture.connection.sendAudio(any()) }
                    fixture.frame(1)

                    fun utterance(endMs: Long) = fixture.onProvider.captured(
                        SonioxRealtimeTranscriptionEvent.Tokens(
                            listOf(
                                TranscriptToken("안녕", endMs - 100, endMs, true, null, null),
                                TranscriptToken("<end>", endMs, endMs, true, null, null),
                            ),
                        ),
                    )
                    utterance(100)
                    // 받은 소리(200ms) 뒤에 끝난 발화는 그 끝을 실은 조각이 없어 안 잰다. 어느 조각에서 재는지는 ChunkRouterTest 가 본다
                    utterance(5_000)

                    meters.timerCount("transcription.final.latency") shouldBe 1
                }
            }
        }
    })
