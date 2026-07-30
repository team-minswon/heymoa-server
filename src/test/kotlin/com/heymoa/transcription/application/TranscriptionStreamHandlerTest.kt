package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionClient
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.elevenlabs.ElevenLabsRealtimeTranscriptionEvent
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class TranscriptionStreamHandlerTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AC"

        fun fixture(
            drainTimeout: Duration = Duration.ofMillis(50),
            order: MutableList<String> = mutableListOf(),
        ): Fixture {
            val lifecycle = mockk<TranscriptionSessionLifecycleHandler>()
            val persistence = mockk<PersistTranscriptSegmentHandler>()
            val client = mockk<ElevenLabsRealtimeTranscriptionClient>()
            val connection = mockk<ElevenLabsRealtimeTranscriptionConnection>()
            val metrics = mockk<TranscriptionMetrics>(relaxed = true)
            val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)
            val callback = slot<(ElevenLabsRealtimeTranscriptionEvent) -> Unit>()
            every { lifecycle.requireConnectable(userId, sessionId) } answers {
                order += "authorize"
                noteId
            }
            every { lifecycle.activate(userId, sessionId) } answers {
                order += "activate"
                mockk()
            }
            every { lifecycle.complete(sessionId) } answers {
                order += "complete"
                mockk()
            }
            every { lifecycle.interrupt(any(), any()) } just Runs
            every { client.connect(capture(callback)) } answers {
                order += "elevenlabs"
                connection
            }
            every { connection.sendAudio(any()) } just Runs
            every { connection.commit() } just Runs
            every { connection.close() } just Runs
            every { persistence(any()) } answers {
                val command = firstArg<PersistTranscriptSegmentCommand>()
                order += "persist-${command.sequence}"
                TranscriptSegmentResult(
                    segmentId = "0HZX2K7M9Q4A${command.sequence}",
                    transcriptionSessionId = command.sessionId,
                    sequence = command.sequence,
                    text = command.text.trim(),
                    startedAtMs = command.startedAtMs,
                    endedAtMs = command.endedAtMs,
                )
            }
            val handler = TranscriptionStreamHandler(
                lifecycle,
                persistence,
                client,
                properties(drainTimeout),
                metrics,
                eventPublisher,
            )
            return Fixture(handler, lifecycle, persistence, client, connection, eventPublisher, callback, order)
        }

        fun Fixture.connect(
            events: MutableList<TranscriptionStreamEvent> = mutableListOf(),
        ): MutableList<TranscriptionStreamEvent> {
            handler.connect(userId, sessionId) {
                order += it::class.simpleName!!
                events += it
            }
            return events
        }

        fun Fixture.providerFinal(text: String) {
            callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed(text))
        }

        /**
         * 이후의 provider 재연결이 새 connection을 받게 합니다.
         * `callback`이 새 lambda로 다시 캡처되므로 `callback.captured`는 새 세대를 가리킵니다.
         */
        fun Fixture.reconnectTo(): ElevenLabsRealtimeTranscriptionConnection {
            val reconnected = mockk<ElevenLabsRealtimeTranscriptionConnection>(relaxed = true)
            every { client.connect(capture(callback)) } answers {
                order += "elevenlabs-reconnect"
                reconnected
            }
            return reconnected
        }

        describe("ElevenLabs 전사 stream은") {
            it("provider 준비와 DB 활성화 뒤 connected를 보낸다") {
                val fixture = fixture()

                fixture.connect()

                fixture.order.shouldContainExactly("authorize", "elevenlabs", "activate", "Connected")
            }

            it("provider 연결 실패를 STT connection error로 중단한다") {
                val fixture = fixture()
                every { fixture.client.connect(any()) } throws IllegalStateException("connect")
                val events = mutableListOf<TranscriptionStreamEvent>()

                fixture.handler.connect(userId, sessionId, events::add)

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.STT_PROVIDER_ERROR) }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED,
                    "실시간 전사 서버에 연결하지 못했습니다.",
                )
            }

            it("provider가 연결 반환 직전에 실패하면 제거된 session을 활성화하지 않는다") {
                val fixture = fixture()
                val events = mutableListOf<TranscriptionStreamEvent>()
                every { fixture.client.connect(capture(fixture.callback)) } answers {
                    fixture.callback.captured(
                        ElevenLabsRealtimeTranscriptionEvent.Error("transcriber_error", "failed"),
                    )
                    fixture.connection
                }

                fixture.handler.connect(userId, sessionId, events::add)

                verify(exactly = 0) { fixture.lifecycle.activate(userId, sessionId) }
                verify { fixture.connection.close() }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "실시간 전사 처리에 실패했습니다.",
                )
            }

            it("commit 전에 provider partial snapshot을 그대로 보낸다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("안녕"))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("안녕하세요"))

                events.filterIsInstance<TranscriptionStreamEvent.Partial>().map { it.text }
                    .shouldContainExactly("안녕", "안녕하세요")
                events.filterIsInstance<TranscriptionStreamEvent.Partial>().map {
                    it.utteranceId
                }.distinct().size shouldBe
                    1
                verify(exactly = 1) {
                    fixture.eventPublisher.publishEvent(
                        match<NoteTranscriptPartialEvent> {
                            it.noteId == noteId &&
                                it.transcriptionSessionId == sessionId &&
                                it.text == "안녕하세요"
                        },
                    )
                }
            }

            it("트랜잭션 밖 토픽 발행 실패가 녹음자 전사를 끊지 않는다") {
                val fixture = fixture()
                every { fixture.eventPublisher.publishEvent(any()) } throws IllegalStateException("broker")
                val events = fixture.connect()

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("안녕"))

                events.filterIsInstance<TranscriptionStreamEvent.Partial>().single().text shouldBe "안녕"
                verify(exactly = 0) {
                    fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)
                }
            }

            it("committed final은 DB 저장 반환 뒤에만 보낸다") {
                val fixture = fixture()
                fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed("확정"))

                fixture.order.takeLast(2).shouldContainExactly("persist-1", "Final")
                verify(exactly = 1) {
                    fixture.eventPublisher.publishEvent(
                        match<NoteTranscriptFinalEvent> {
                            it.noteId == noteId &&
                                it.transcriptionSessionId == sessionId &&
                                it.sequence == 1L &&
                                it.text == "확정"
                        },
                    )
                }
            }

            it("VAD commit마다 새 utterance와 증가하는 sequence를 사용한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("하나"))
                fixture.providerFinal("하나")
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("둘"))
                fixture.providerFinal("둘")

                events.filterIsInstance<TranscriptionStreamEvent.Final>().map { it.sequence }
                    .shouldContainExactly(1, 2)
                events.filterIsInstance<TranscriptionStreamEvent.Final>().map {
                    it.transcriptionSessionId
                }.shouldContainExactly(sessionId, sessionId)
                events.filterIsInstance<TranscriptionStreamEvent.Final>().map {
                    it.utteranceId
                }.distinct().size shouldBe
                    2
            }

            it("빈 final은 저장하거나 전송하지 않는다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                fixture.providerFinal("   ")

                verify(exactly = 0) { fixture.persistence(any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Final>().size shouldBe 0
            }

            it("browser commit은 빈 buffer에서 provider commit을 보내지 않는다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.commit(sessionId)

                verify(exactly = 0) { fixture.connection.commit() }
            }

            it("browser commit 직후 stop해도 진행 중인 committed final을 기다린다") {
                val fixture = fixture(drainTimeout = Duration.ofSeconds(1))
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.handler.commit(sessionId)

                val stopped = CompletableFuture.runAsync { fixture.handler.stop(sessionId) }
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed("확정"))
                stopped.get(1, TimeUnit.SECONDS)

                verify { fixture.persistence(any()) }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("권장 최대 길이인 1초 PCM frame을 한 번에 전달한다") {
                val fixture = fixture()
                fixture.connect()
                val audio = ByteArray(48_000)

                fixture.handler.receiveAudio(sessionId, audio)

                verify(exactly = 1) { fixture.connection.sendAudio(audio) }
                verify(exactly = 0) { fixture.connection.commit() }
            }

            it("빈 frame과 홀수 byte 및 최대 크기 초과 frame을 client protocol error로 중단한다") {
                listOf(byteArrayOf(), byteArrayOf(0), ByteArray(48_002)).forEach { audio ->
                    val fixture = fixture()
                    val events = fixture.connect()

                    fixture.handler.receiveAudio(sessionId, audio)

                    verify {
                        fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR)
                    }
                    events.last() shouldBe TranscriptionStreamEvent.Error(
                        TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                        "PCM 오디오 frame은 비어 있지 않은 짝수 byte이며 허용된 최대 크기 이하여야 합니다.",
                    )
                }
            }

            it("stop은 남은 audio commit과 committed final drain 뒤 session을 완료한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("확정"))
                every { fixture.connection.commit() } answers { fixture.providerFinal("확정") }

                fixture.handler.stop(sessionId)

                verify { fixture.lifecycle.complete(sessionId) }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("stop 직전 partial이 아직 없어도 남은 audio를 commit한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                every { fixture.connection.commit() } answers {
                    fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed("확정"))
                }

                fixture.handler.stop(sessionId)

                verify {
                    fixture.persistence(
                        PersistTranscriptSegmentCommand(
                            sessionId = sessionId,
                            sequence = 1,
                            text = "확정",
                            startedAtMs = 0,
                            endedAtMs = 0,
                        ),
                    )
                    fixture.lifecycle.complete(sessionId)
                }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("VAD final 뒤 남은 무음 audio의 빈 stop commit도 정상 완료한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("확정"))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed("확정"))
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                every { fixture.connection.commit() } answers {
                    fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed(""))
                }

                fixture.handler.stop(sessionId)

                verify(exactly = 1) { fixture.connection.commit() }
                verify(exactly = 1) { fixture.persistence(any()) }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("빈 stop commit의 insufficient audio 오류는 정상 종료로 처리한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                every { fixture.connection.commit() } answers {
                    fixture.callback.captured(
                        ElevenLabsRealtimeTranscriptionEvent.Error(
                            "insufficient_audio_activity",
                            "not enough audio activity",
                        ),
                    )
                    fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1000, "no activity"))
                }

                fixture.handler.stop(sessionId)

                verify { fixture.lifecycle.complete(sessionId) }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("audio가 없으면 provider commit 없이 바로 완료한다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.handler.stop(sessionId)

                verify(exactly = 0) { fixture.connection.commit() }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("stop drain timeout은 STT_PROVIDER_ERROR로 중단한다") {
                val fixture = fixture(drainTimeout = Duration.ofMillis(5))
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("미확정"))

                fixture.handler.stop(sessionId)

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.STT_PROVIDER_ERROR) }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "전사 완료 응답을 기다리는 중 시간이 초과되었습니다.",
                )
            }

            it("disconnect는 provider를 닫고 CLIENT_DISCONNECTED로 중단한다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.disconnect(sessionId)

                verify { fixture.connection.close() }
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED) }
            }

            it("provider가 보낸 protocol error는 재연결하지 않고 STT_PROVIDER_ERROR로 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.callback.captured(
                    ElevenLabsRealtimeTranscriptionEvent.Error("transcriber_error", "detail"),
                )

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.STT_PROVIDER_ERROR) }
                verify(exactly = 1) { fixture.client.connect(any()) }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "실시간 전사 처리에 실패했습니다.",
                )
            }

            it("provider 소켓이 닫히면 session을 유지하고 새 connection으로 전사를 이어간다") {
                listOf(
                    ElevenLabsRealtimeTranscriptionEvent.Closed(1000, ""),
                    ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""),
                    ElevenLabsRealtimeTranscriptionEvent.Error(
                        ElevenLabsRealtimeTranscriptionClient.CONNECTION_ERROR_CODE,
                        "reset",
                    ),
                ).forEach { termination ->
                    val fixture = fixture()
                    val events = fixture.connect()
                    fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                    fixture.providerFinal("하나")
                    val reconnected = fixture.reconnectTo()

                    fixture.callback.captured(termination)
                    fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                    fixture.providerFinal("둘")

                    verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                    verify { fixture.connection.close() }
                    verify { reconnected.sendAudio(any()) }
                    events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 0
                    events.filterIsInstance<TranscriptionStreamEvent.Final>().map { it.sequence }
                        .shouldContainExactly(1, 2)
                }
            }

            it("audio 전송 실패로 감지한 소켓 종료도 재연결한다") {
                val fixture = fixture()
                val events = fixture.connect()
                every { fixture.connection.sendAudio(any()) } throws IllegalStateException("closed")
                val reconnected = fixture.reconnectTo()

                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                verify { reconnected.sendAudio(any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 0
            }

            it("교체된 connection의 뒤늦은 종료 이벤트는 새 session을 죽이지 않는다") {
                val fixture = fixture()
                val events = fixture.connect()
                val stale = fixture.callback.captured
                fixture.reconnectTo()
                stale(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""))

                stale(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""))
                stale(ElevenLabsRealtimeTranscriptionEvent.Error("transcriber_error", "late"))

                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                verify(exactly = 2) { fixture.client.connect(any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 0
            }

            it("전송 실패로 버린 frame도 타임라인에 넣어 다음 segment 시각을 앞당기지 않는다") {
                val fixture = fixture()
                val events = fixture.connect()
                val frame = ByteArray(4_800) // PCM 24kHz·16bit 기준 100ms

                fixture.handler.receiveAudio(sessionId, frame)
                every { fixture.connection.sendAudio(any()) } throws IllegalStateException("closed")
                fixture.reconnectTo()
                fixture.handler.receiveAudio(sessionId, frame)
                fixture.handler.receiveAudio(sessionId, frame)
                fixture.providerFinal("확정")

                val final = events.filterIsInstance<TranscriptionStreamEvent.Final>().single()
                final.startedAtMs shouldBe 200
                final.endedAtMs shouldBe 300
            }

            it("최초 connection 등록 전 소켓 종료는 재연결하지 않고 중단한다") {
                val fixture = fixture()
                val events = mutableListOf<TranscriptionStreamEvent>()
                every { fixture.client.connect(capture(fixture.callback)) } answers {
                    fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""))
                    fixture.connection
                }

                fixture.handler.connect(userId, sessionId, events::add)

                verify(exactly = 0) { fixture.lifecycle.activate(userId, sessionId) }
                verify(exactly = 1) { fixture.client.connect(any()) }
                verify { fixture.connection.close() }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "실시간 전사 처리에 실패했습니다.",
                )
            }

            it("응답 없이 폐기된 commit의 sequence를 재연결 뒤 다시 쓴다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.handler.commit(sessionId)
                fixture.reconnectTo()

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""))
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.providerFinal("확정")

                events.filterIsInstance<TranscriptionStreamEvent.Final>().map { it.sequence }
                    .shouldContainExactly(1)
            }

            it("commit 전송 실패로 폐기된 sequence도 재연결 뒤 다시 쓴다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                every { fixture.connection.commit() } throws IllegalStateException("closed")
                fixture.reconnectTo()

                fixture.handler.commit(sessionId)
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.providerFinal("확정")

                events.filterIsInstance<TranscriptionStreamEvent.Final>().map { it.sequence }
                    .shouldContainExactly(1)
            }

            it("응답 없이 폐기된 commit의 utteranceId도 되살려 남은 partial이 정리되게 한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("안녕"))
                fixture.handler.commit(sessionId)
                fixture.reconnectTo()

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""))
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.providerFinal("확정")

                val partial = events.filterIsInstance<TranscriptionStreamEvent.Partial>().single()
                val final = events.filterIsInstance<TranscriptionStreamEvent.Final>().single()
                final.utteranceId shouldBe partial.utteranceId
            }

            it("재연결 뒤 final이 끊기기 전 partial과 같은 utteranceId를 이어받는다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Partial("안녕"))
                fixture.reconnectTo()

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, ""))
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.providerFinal("회의 시작합니다")

                val stale = events.filterIsInstance<TranscriptionStreamEvent.Partial>().single()
                val final = events.filterIsInstance<TranscriptionStreamEvent.Final>().single()
                final.utteranceId shouldBe stale.utteranceId
            }

            it("재연결 뒤 stop은 응답 없는 옛 commit을 기다리지 않고 완료한다") {
                val fixture = fixture()
                fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.handler.commit(sessionId)
                fixture.reconnectTo()

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1000, ""))
                fixture.handler.stop(sessionId)

                verify { fixture.lifecycle.complete(sessionId) }
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
            }

            it("연속 재연결이 상한을 넘으면 한 번만 STT_PROVIDER_ERROR로 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.reconnectTo()

                repeat(4) { fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, "")) }

                verify(exactly = 1) {
                    fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.STT_PROVIDER_ERROR)
                }
                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 1
            }

            it("확정 전사가 오면 재연결 상한이 초기화된다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.reconnectTo()

                repeat(3) { fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, "")) }
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                fixture.providerFinal("확정")
                repeat(3) { fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Closed(1006, "")) }

                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 0
            }

            it("DB 저장 실패는 final 없이 INTERNAL_ERROR로 중단한다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } throws IllegalStateException("db")
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                fixture.callback.captured(ElevenLabsRealtimeTranscriptionEvent.Committed("확정"))

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) }
                events.filterIsInstance<TranscriptionStreamEvent.Final>().size shouldBe 0
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                    "확정 전사를 저장하지 못했습니다.",
                )
            }

            it("회의 중 insufficient audio 오류는 정상 종료로 삼키지 않는다") {
                // stop 경로의 "확정할 audio 없음"과 같은 code가 회의 중에 오는 경우다.
                // closing 검사를 빼면 pendingCommits를 비우고 ignoreProviderTermination을 켜므로
                // 전사가 오류 한 줄 없이 조용히 죽는다 — client는 끝난 줄도 모른다.
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                fixture.callback.captured(
                    ElevenLabsRealtimeTranscriptionEvent.Error(
                        "insufficient_audio_activity",
                        "not enough audio activity",
                    ),
                )

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.STT_PROVIDER_ERROR) }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED,
                    "실시간 전사 처리에 실패했습니다.",
                )
            }

            it("완료된 session에 뒤늦게 도착한 provider 이벤트는 무시한다") {
                // stop이 contexts에서 지운 뒤 provider 이벤트가 도착하는 경우다. 이벤트 콜백은
                // provider 스레드에서 오므로 stop과 순서가 보장되지 않는다.
                //
                // `handleProviderEvent`의 `contexts[sessionId] !== context` 검사는 이 테스트로
                // 죽지 않는다(돌연변이 확인). context를 map에서 지우는 모든 경로가 terminal도
                // 함께 세우므로 하류 가드가 이미 막는 **등가 돌연변이**다. 어떤 테스트로도
                // 구분할 수 없어 커버리지로 남긴다 — 여기서 못박는 것은 관찰 가능한 계약,
                // 즉 "끝난 session에 이벤트가 덧붙거나 interrupt가 다시 불리지 않는다"다.
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.stop(sessionId)
                val completedCount = events.size

                fixture.callback.captured(
                    ElevenLabsRealtimeTranscriptionEvent.Error(
                        ElevenLabsRealtimeTranscriptionClient.CONNECTION_ERROR_CODE,
                        "reset",
                    ),
                )
                fixture.providerFinal("늦은 확정")

                events.size shouldBe completedCount
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                verify(exactly = 1) { fixture.lifecycle.complete(sessionId) }
            }

            it("stop이 drain 중일 때 도착한 audio는 provider로 보내지 않는다") {
                // client가 stop과 audio를 거의 동시에 보내는 경우다. STOMP frame은 stop과 다른
                // 스레드로 오므로 순서가 보장되지 않는다.
                //
                // stop이 **끝난 뒤**로는 이 가드에 닿지 않는다 — contexts에서 지워져
                // requireContext가 먼저 던진다(그렇게 짰다가 테스트가 알려 줬다). 닿는 창은
                // stop이 락을 잡고 drain하는 동안뿐이라, commit 콜백 안에서 부른다. 락이
                // 재진입이므로 프로덕션의 대기 후 진입과 같은 지점을 지난다.
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                var duringStop: Result<Unit>? = null
                every { fixture.connection.commit() } answers {
                    // 이 시점에 context.closing = true이고 락은 stop이 들고 있다.
                    duringStop = runCatching {
                        fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                        fixture.handler.receiveAudio(sessionId, byteArrayOf(0))
                    }
                    fixture.providerFinal("확정")
                }

                fixture.handler.stop(sessionId)

                duringStop?.isSuccess shouldBe true
                // 첫 audio(정상 frame) 하나만 나갔다 — stop 중에 도착한 둘은 버려졌다.
                verify(exactly = 1) { fixture.connection.sendAudio(any()) }
                // 잘못된 frame도 Error를 만들지 않는다. 이미 Completed를 보낸 뒤라 뒤늦은
                // Error는 client의 상태를 되돌린다.
                events.filterIsInstance<TranscriptionStreamEvent.Error>().shouldBeEmpty()
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("같은 session의 두 번째 connection을 거부한다") {
                val fixture = fixture()
                fixture.connect()

                shouldThrow<DuplicateTranscriptionConnectionException> {
                    fixture.handler.connect(userId, sessionId) {}
                }
            }
        }
    }) {
    private data class Fixture(
        val handler: TranscriptionStreamHandler,
        val lifecycle: TranscriptionSessionLifecycleHandler,
        val persistence: PersistTranscriptSegmentHandler,
        val client: ElevenLabsRealtimeTranscriptionClient,
        val connection: ElevenLabsRealtimeTranscriptionConnection,
        val eventPublisher: ApplicationEventPublisher,
        val callback: io.mockk.CapturingSlot<(ElevenLabsRealtimeTranscriptionEvent) -> Unit>,
        val order: MutableList<String>,
    )

    companion object {
        private fun properties(drainTimeout: Duration) = TranscriptionProperties(
            readyTimeout = Duration.ofMinutes(1),
            websocket = TranscriptionProperties.WebSocketProperties(
                DataSize.ofMegabytes(1),
                DataSize.ofKilobytes(16),
                Duration.ofMinutes(1),
                Duration.ofSeconds(5),
                DataSize.ofMegabytes(1),
            ),
            elevenlabs = TranscriptionProperties.ElevenLabsProperties(
                "test-key",
                URI("wss://api.elevenlabs.io/v1/speech-to-text/realtime"),
                Duration.ofSeconds(5),
                drainTimeout,
                Duration.ofSeconds(1),
                0.4,
            ),
        )
    }
}
