package com.heymoa.transcription.application

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.dto.ActivatedTranscriptionSession
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionClient
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionEvent
import com.heymoa.transcription.infra.soniox.SonioxRealtimeTranscriptionException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeIn
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.util.unit.DataSize
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * **provider 흐름만 본다.** 좌표 계산은 `UtteranceAccumulator`·`MeetingAxis` 가, 적재 판단은
 * `SessionAudioBuffer` 가 각자 자기 테스트에서 본다 — 여기서 또 보면 같은 것을 두 번 단언한다.
 *
 * 커밋 기반 테스트가 통째로 사라졌다 (APP-417). 브라우저가 확정 시점을 정하지 않고 업체가
 * `<end>` 를 스스로 내므로, 「commit 을 보냈나」로 검증할 것이 없어졌다.
 */
class TranscriptionStreamHandlerTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AN"

        fun token(text: String, startMs: Long = 0, endMs: Long = 400, isFinal: Boolean = true) =
            SonioxRealtimeTranscriptionEvent.Token(text, startMs, endMs, isFinal, null, null)

        fun fixture(
            drainTimeout: Duration = Duration.ofSeconds(10),
            ingestOn: Boolean = false,
            keepaliveIdleAfter: Duration = Duration.ofSeconds(8),
            keepaliveMaxIdle: Duration = Duration.ofMinutes(5),
        ): Fixture {
            val lifecycle = mockk<TranscriptionSessionLifecycleHandler>()
            val persistence = mockk<PersistTranscriptSegmentHandler>()
            val client = mockk<SonioxRealtimeTranscriptionClient>()
            val connection = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true)
            val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)
            val ingest = mockk<AudioIngestHandler>()
            val metrics = TranscriptionMetrics()
            val callback = slot<(SonioxRealtimeTranscriptionEvent) -> Unit>()
            val order = mutableListOf<String>()

            every { ingest.enabled } returns ingestOn
            if (ingestOn) {
                every { ingest.nextObjectSeq(sessionId) } returns 0
                // 30초 간격이라 테스트가 보내는 조각으로는 저절로 안 나간다 — 밀어야만 나간다
                every { ingest.newBuffer() } answers {
                    SessionAudioBuffer(
                        limitBytes = 5L * 1024 * 1024,
                        flushInterval = Duration.ofSeconds(30),
                        captureJumpThresholdSamples = Long.MAX_VALUE,
                    )
                }
                every { ingest.ingest(any(), any(), any(), any()) } answers {
                    val pending = arg<SessionAudioBuffer.PendingObject>(3)
                    order += "ingest:" + pending.audio.size
                    AudioObject.create(
                        transcriptionSessionId = sessionId,
                        objectSeq = arg(2),
                        s3Key = "k",
                        bytes = pending.audio.size.toLong(),
                        checksum = "c",
                        firstChunkSeq = pending.firstChunkSeq,
                        lastChunkSeq = pending.lastChunkSeq,
                        captureStartSamples = pending.captureStartSamples,
                    )
                }
            }
            every { lifecycle.requireConnectable(userId, sessionId) } answers {
                order += "authorize"
                noteId
            }
            every { lifecycle.activate(userId, sessionId) } answers {
                order += "activate"
                ActivatedTranscriptionSession(sessionId, noteOffsetMs = 0)
            }
            every { lifecycle.sealAudio(any(), any(), any(), any(), any()) } just Runs
            every { lifecycle.complete(sessionId) } answers {
                order += "complete"
                mockk()
            }
            every { lifecycle.interrupt(any(), any()) } just Runs
            every { lifecycle.isActive(sessionId) } returns true
            every { client.connect(any(), any(), capture(callback)) } answers {
                order += "soniox"
                connection
            }
            every { persistence(any()) } answers {
                val command = firstArg<PersistTranscriptSegmentCommand>()
                order += "persist"
                TranscriptSegmentResult(
                    segmentId = "0HZX2K7M9Q4A1",
                    transcriptionSessionId = command.sessionId,
                    sequence = 1,
                    text = command.text,
                    startedAtMs = command.startedAtMs,
                    endedAtMs = command.endedAtMs,
                )
            }
            val handler = TranscriptionStreamHandler(
                lifecycle,
                persistence,
                client,
                jacksonObjectMapper(),
                properties(drainTimeout, keepaliveIdleAfter, keepaliveMaxIdle),
                metrics,
                eventPublisher,
                ingest,
                Clock.systemUTC(),
            )
            return Fixture(
                handler, lifecycle, persistence, client, connection, eventPublisher, ingest, callback, order,
            )
        }

        fun Fixture.connect(): MutableList<TranscriptionStreamEvent> {
            val events = mutableListOf<TranscriptionStreamEvent>()
            handler.connect(userId, sessionId) {
                order += it::class.simpleName!!
                events += it
            }
            return events
        }

        fun Fixture.audio(bytes: ByteArray = byteArrayOf(0, 0)) {
            handler.receiveAudio(sessionId, nextChunkSeq++, nextCaptureSamples, bytes)
            if (bytes.isNotEmpty()) nextCaptureSamples += bytes.size / 2
        }

        fun Fixture.tokens(vararg tokens: SonioxRealtimeTranscriptionEvent.Token) {
            callback.captured(SonioxRealtimeTranscriptionEvent.Tokens(tokens.toList()))
        }

        /** 이후 재연결이 새 connection 을 받게 한다. `callback` 이 새 스트림을 가리킨다. */
        fun Fixture.reconnectTo(): SonioxRealtimeTranscriptionConnection {
            val reconnected = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true)
            every { client.connect(any(), any(), capture(callback)) } answers {
                order += "soniox-reconnect"
                reconnected
            }
            return reconnected
        }

        describe("Soniox 전사 stream 은") {
            it("provider 준비와 DB 활성화 뒤 connected 를 보낸다") {
                val fixture = fixture()

                fixture.connect()

                fixture.order.shouldContainExactly("authorize", "soniox", "activate", "Connected")
            }

            it("provider 연결 실패를 STT connection error 로 중단한다") {
                val fixture = fixture()
                every { fixture.client.connect(any(), any(), any()) } throws
                    SonioxRealtimeTranscriptionException.Connection("down")

                val events = fixture.connect()

                (events.single() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.STT_CONNECTION_FAILED
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.STT_PROVIDER_ERROR) }
            }

            // **자리를 비우는 것과 던지는 것은 다른 일이다.** 활성화가 깨졌는데 `contexts` 에
            // 남겨 두면 그 세션은 다시 붙을 수 없다 — 재시도가 전부 중복 연결로 거절된다.
            it("활성화가 실패하면 provider 를 닫고 자리를 비워 다시 붙을 수 있게 한다") {
                val fixture = fixture()
                every { fixture.lifecycle.activate(userId, sessionId) } throws IllegalStateException("활성화 실패")

                shouldThrow<IllegalStateException> { fixture.connect() }

                verify { fixture.connection.close() }
                every { fixture.lifecycle.activate(userId, sessionId) } returns
                    ActivatedTranscriptionSession(sessionId, noteOffsetMs = 0)
                fixture.connect().last() shouldBe TranscriptionStreamEvent.Connected(sessionId)
            }

            // 비확정은 다음 응답에서 통째로 바뀐다. 저장하면 어느 것도 최종이 아니다.
            it("비확정 토큰은 화면으로만 나가고 저장하지 않는다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.tokens(token("오늘", isFinal = false))

                val partial = events.last() as TranscriptionStreamEvent.Partial
                // 아직 확정된 토큰이 없다 — 전부 미확정 토막으로 나간다.
                partial.confirmedText shouldBe ""
                partial.pendingText shouldBe "오늘"
                verify(exactly = 0) { fixture.persistence(any()) }
            }

            it("발화 끝 표시에서 저장하고 그 뒤에만 final 을 보낸다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.tokens(token("오늘 회의"), token("<end>", 400, 400))

                // 저장이 final 보다 먼저다 — 화면에 뜬 문장이 DB 에 없는 창이 없어야 한다
                fixture.order.shouldContainExactly("authorize", "soniox", "activate", "Connected", "persist", "Final")
                (events.last() as TranscriptionStreamEvent.Final).text shouldBe "오늘 회의"
                verify {
                    fixture.eventPublisher.publishEvent(
                        match<NoteTranscriptFinalEvent> { it.noteId == noteId && it.text == "오늘 회의" },
                    )
                }
            }

            it("발화마다 새 utteranceId 를 쓴다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.tokens(token("하나"), token("<end>", 400, 400))
                fixture.tokens(token("둘", 400, 800), token("<end>", 800, 800))

                events.filterIsInstance<TranscriptionStreamEvent.Final>()
                    .map { it.utteranceId }.distinct().size shouldBe 2
            }

            // **APP-476.** 두 사람이 거의 동시에 말을 맺으면 한 응답에 표시가 둘 온다.
            // 발화를 하나만 꺼내던 때는 앞엣것이 저장도 발행도 없이 사라졌다.
            it("한 응답에 발화 끝이 둘이면 둘 다 저장하고 final 도 둘 보내며 꼬리는 새 id 로 나간다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.tokens(
                    token("지식 그래프 좋네요", 0, 2_000),
                    token("<end>", 2_000, 2_000),
                    token("네", 2_100, 2_300),
                    token("<end>", 2_300, 2_300),
                    token(" 그러면", 2_400, 2_700),
                )

                verify(exactly = 2) { fixture.persistence(any()) }
                val finals = events.filterIsInstance<TranscriptionStreamEvent.Final>()
                finals.map { it.text } shouldBe listOf("지식 그래프 좋네요", "네")
                // 발화마다 제 id 를 든다 — 같은 id 면 화면에서 뒤엣것이 앞엣것을 지운다
                finals.map { it.utteranceId }.distinct().size shouldBe 2
                // **꼬리는 id 가 두 번 회전한 뒤에 나간다.** 둘 중 어느 것과도 같으면 안 된다 —
                // 화면이 그 id 의 final 로 이 글자를 지운다
                val partial = events.filterIsInstance<TranscriptionStreamEvent.Partial>().single()
                partial.confirmedText shouldBe "그러면"
                partial.utteranceId shouldNotBeIn finals.map { it.utteranceId }
            }

            // **APP-477.** 표시 뒤에 남은 토큰은 다음 발화의 첫 글자다. 앞서 보내면 끝나는
            // 발화의 id 를 달고 나가고, 바로 뒤 final 이 그 id 를 끝내면서 화면이 그 글자를
            // 같이 지운다. 계약이 utteranceId 를 발화 경계의 기준으로 정의한다.
            it("표시 뒤에 남은 글자는 final 다음에 새 utteranceId 로 나간다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.tokens(
                    token("안녕하세요", 0, 2_000),
                    token("<end>", 2_000, 2_000),
                    token(" 다음", 2_100, 2_400),
                )

                // 저장·final 이 먼저고 partial 이 뒤다
                fixture.order.shouldContainExactly(
                    "authorize",
                    "soniox",
                    "activate",
                    "Connected",
                    "persist",
                    "Final",
                    "Partial",
                )
                val final = events.filterIsInstance<TranscriptionStreamEvent.Final>().single()
                val partial = events.filterIsInstance<TranscriptionStreamEvent.Partial>().single()
                final.text shouldBe "안녕하세요"
                partial.confirmedText shouldBe "다음"
                // **끝난 발화의 id 를 달면 안 된다.** 화면이 그 id 의 final 로 이 글자를 지운다
                partial.utteranceId shouldNotBe final.utteranceId
            }

            // 첫 발화 저장이 실패하면 `failLocked` 가 세션을 끝내고 소리를 봉인한다.
            // 거기서 안 멈추면 이미 닫힌 세션에 행이 더 들어가고, 노트 토픽으로도 나간다.
            it("여러 발화 중 첫 저장이 실패하면 뒤엣것을 저장하지 않는다") {
                val fixture = fixture()
                fixture.connect()
                every { fixture.persistence(any()) } throws IllegalStateException("저장 실패")

                fixture.tokens(
                    token("앞말", 0, 2_000),
                    token("<end>", 2_000, 2_000),
                    token("네", 2_100, 2_300),
                    token("<end>", 2_300, 2_300),
                )

                verify(exactly = 1) { fixture.persistence(any()) }
                verify(exactly = 0) {
                    fixture.eventPublisher.publishEvent(any<NoteTranscriptFinalEvent>())
                }
            }

            // 소켓은 `emit` 의 terminal 검사가 막지만 **노트 토픽은 안 막힌다.** 루프가
            // 멈추면서 `emitPartial` 까지 안 도는 것이 그 자리를 대신 지킨다.
            it("저장이 실패해 세션이 끝나면 남은 글자의 partial 도 안 나간다") {
                val fixture = fixture()
                fixture.connect()
                every { fixture.persistence(any()) } throws IllegalStateException("저장 실패")

                fixture.tokens(
                    token("앞말", 0, 2_000),
                    token("<end>", 2_000, 2_000),
                    token(" 다음", 2_100, 2_400),
                )

                verify(exactly = 0) {
                    fixture.eventPublisher.publishEvent(any<NoteTranscriptPartialEvent>())
                }
            }

            // 뒷정리는 남은 발화를 저장한 **뒤에** terminal 을 세운다. 그 저장이 실패하면
            // 틈으로 다시 들어와 봉인·중단 처리·오류 발송이 전부 두 벌 난다.
            it("저장이 실패하며 남은 글자까지 실패해도 뒷정리는 한 번만 돈다") {
                val fixture = fixture()
                val events = fixture.connect()
                every { fixture.persistence(any()) } throws IllegalStateException("저장 실패")

                // 꼬리가 있어야 뒷정리 안의 drain 이 저장을 한 번 더 시도한다 — 그 두 번째
                // 실패가 재진입을 만든다. 꼬리가 없으면 이 결함이 안 난다
                fixture.tokens(
                    token("앞말", 0, 2_000),
                    token("<end>", 2_000, 2_000),
                    token(" 다음", 2_100, 2_400),
                )

                events.filterIsInstance<TranscriptionStreamEvent.Error>() shouldHaveSize 1
                verify(exactly = 1) { fixture.lifecycle.interrupt(sessionId, any()) }
                verify(exactly = 1) { fixture.lifecycle.sealAudio(any(), any(), any(), any(), any()) }
            }

            it("빈 frame 과 홀수 byte 및 최대 크기 초과를 client protocol error 로 중단한다") {
                listOf(byteArrayOf(), byteArrayOf(0), ByteArray(32_002)).forEach { invalid ->
                    val fixture = fixture()
                    val events = fixture.connect()

                    fixture.audio(invalid)

                    (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                        TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME
                }
            }

            it("stop 은 종료 신호를 보내고 finished 를 기다린 뒤 완료한다") {
                val fixture = fixture(drainTimeout = Duration.ofSeconds(1))
                val events = fixture.connect()
                fixture.audio()

                val stopped = CompletableFuture.runAsync { fixture.handler.stop(sessionId, 0) }
                Thread.sleep(50)
                fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Finished)
                stopped.get(1, TimeUnit.SECONDS)

                verify { fixture.connection.finish() }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
                verify { fixture.lifecycle.sealAudio(sessionId, any(), any(), 0, RecordingSeal.COMPLETE) }
            }

            // 완료 저장이 깨졌는데 `Completed` 를 보내면 브라우저는 끝난 줄 알고 떠나고 세션 행은
            // ACTIVE 로 남는다. 그 상태는 워치독이 한참 뒤에야 줍는다.
            it("완료 저장이 실패하면 INTERNAL_ERROR 를 보내고 중단으로 남긴다") {
                val fixture = fixture(drainTimeout = Duration.ofSeconds(1))
                val events = fixture.connect()
                every { fixture.lifecycle.complete(sessionId) } throws IllegalStateException("완료 저장 실패")

                val stopped = CompletableFuture.runAsync { fixture.handler.stop(sessionId, 0) }
                Thread.sleep(50)
                fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Finished)
                stopped.get(1, TimeUnit.SECONDS)

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.INTERNAL_ERROR
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) }
            }

            // 봉인을 안 남기면 `audio_retained` 가 false 로 남아, S3 에 조각이 멀쩡히 있는데도
            // 화자 분리가 「소리가 없어 건너뜁니다」로 지나간다. 실제로 그렇게 새고 있었다.
            // `<end>` 는 침묵에서 나온다. 쉬지 않고 말하면 안 오고, 그 상태로 끊기면
            // 그때까지 확정된 토큰이 통째로 사라진다 — 실제로 50초 분량이 날아갔다.
            it("끊길 때 <end> 를 못 받은 발화도 저장한다") {
                val fixture = fixture(drainTimeout = Duration.ofMillis(50))
                fixture.connect()
                fixture.tokens(token("쉬지 않고 이어서 말하는 중"))

                fixture.handler.stop(sessionId, 0)

                verify {
                    fixture.persistence(
                        match<PersistTranscriptSegmentCommand> { it.text == "쉬지 않고 이어서 말하는 중" },
                    )
                }
            }

            it("중단해도 올라간 소리는 TRUNCATED 로 봉인한다") {
                val fixture = fixture(drainTimeout = Duration.ofMillis(50))
                fixture.connect()
                fixture.audio()

                fixture.handler.stop(sessionId, 0)

                verify { fixture.lifecycle.sealAudio(sessionId, any(), any(), null, RecordingSeal.TRUNCATED) }
            }

            // **결손이 머리인지 꼬리인지는 봉인 로그 한 줄에서 갈려야 한다.** 그 판정을
            // `headMs` 가 지므로, 이 값이 첫 조각을 가리키는지만 확인한다. 조각마다
            // 갱신되면 늘 0 에 가깝게 나와서 앞이 잘린 세션을 영영 못 본다.
            it("봉인 로그의 headMs 는 첫 조각 기준이고 뒤 조각으로 밀리지 않는다") {
                val logger = LoggerFactory.getLogger(TranscriptionStreamHandler::class.java) as Logger
                val appender = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(appender)
                try {
                    val fixture = fixture(drainTimeout = Duration.ofMillis(50))
                    fixture.connect()
                    Thread.sleep(150) // 활성화와 첫 조각 사이 — headMs 가 잡아야 할 공백
                    fixture.audio()
                    Thread.sleep(150) // 조각 사이 — 여기로 밀리면 안 된다
                    fixture.audio()

                    fixture.handler.stop(sessionId, 0)

                    val seal = appender.list.map { it.formattedMessage }.first { it.startsWith("세션 오디오 봉인") }
                    val headMs = requireNotNull(Regex("headMs=(\\d+)").find(seal)).groupValues[1].toLong()
                    withClue("headMs=$headMs · 첫 조각 기준이면 ~150, 조각마다 갱신하면 ~300") {
                        (headMs in 100..250) shouldBe true
                    }
                } finally {
                    logger.detachAppender(appender)
                }
            }

            it("종료 응답이 안 오면 STT_PROVIDER_ERROR 로 중단한다") {
                val fixture = fixture(drainTimeout = Duration.ofMillis(50))
                val events = fixture.connect()
                fixture.audio()

                fixture.handler.stop(sessionId, 0)

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED
            }

            it("disconnect 는 provider 를 닫고 CLIENT_DISCONNECTED 로 중단한다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.disconnect(sessionId)

                verify { fixture.connection.close() }
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED) }
                // 브라우저가 마지막 번호를 못 알려 준 종료다 — 봉인이 TRUNCATED 로 갈린다
                // 브라우저가 마지막 번호를 못 알려 준 종료다 — 끝을 못 받았으므로 TRUNCATED 다
                verify { fixture.lifecycle.sealAudio(sessionId, any(), any(), null, RecordingSeal.TRUNCATED) }
            }

            // 계약이 끊기로 정한 두 자리다. 안 끊으면 세션은 살아 있는데 브라우저는 자기가
            // 무엇을 잘못 보냈는지 모른 채 소리만 계속 보낸다.
            it("좌표 없는 조각은 INVALID_AUDIO_FRAME 으로 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.handler.invalidAudioFrame(sessionId, "captureSamples 없음")

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR) }
            }

            it("지원하지 않는 STOMP message 는 INVALID_CLIENT_MESSAGE 로 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.handler.clientProtocolError(sessionId)

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.INVALID_CLIENT_MESSAGE
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR) }
            }

            // **Closed 콜백보다 이 경로가 먼저 닿을 수 있다.** 한쪽만 재연결로 보내면 frame
            // 타이밍에 따라 절반만 고쳐지고, 나머지 절반은 멀쩡한 회의가 그냥 죽는다.
            it("소켓에 쓰다 실패해도 세션을 유지하고 새 스트림으로 이어간다") {
                val fixture = fixture()
                val events = fixture.connect()
                every { fixture.connection.sendAudio(any()) } throws IllegalStateException("소켓이 죽었다")
                fixture.reconnectTo()

                fixture.audio()

                events.filterIsInstance<TranscriptionStreamEvent.Error>() shouldHaveSize 0
                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                fixture.order.count { it == "soniox-reconnect" } shouldBe 1
            }

            // 화면으로 가는 길이 끊겼는데 세션을 살려 두면, 아무도 안 보는 전사를 업체에
            // 계속 시킨다 — 업체는 스트림 길이로 과금한다.
            it("화면으로 보내다 실패하면 세션을 INTERNAL_ERROR 로 끝낸다") {
                val fixture = fixture()
                val events = mutableListOf<TranscriptionStreamEvent>()
                // Connected 다음 이벤트(partial)를 내보내는 순간 소켓이 죽는다
                fixture.handler.connect(userId, sessionId) {
                    events += it
                    if (events.size == 2) throw IllegalStateException("소켓이 죽었다")
                }

                fixture.tokens(token("안녕", isFinal = false))

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.INTERNAL_ERROR
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) }
            }

            it("provider 소켓이 닫히면 세션을 유지하고 새 스트림으로 이어간다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.reconnectTo()

                fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Closed(1011, "upstream"))

                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                events.filterIsInstance<TranscriptionStreamEvent.CaptureState>().map { it.state }
                    .shouldContainExactly(
                        TranscriptionStreamEvent.CaptureState.State.DEGRADED,
                        TranscriptionStreamEvent.CaptureState.State.LIVE,
                    )
            }

            // <end> 없이 끊기면 그 발화가 사라진다.
            it("끊길 때 남은 확정 토큰을 마저 저장한다") {
                val fixture = fixture()
                fixture.connect()
                fixture.tokens(token("끊기기 직전"))
                fixture.reconnectTo()

                fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Closed(1011, ""))

                verify { fixture.persistence(match { it.text == "끊기기 직전" }) }
            }

            it("업체가 보낸 오류는 재연결하지 않고 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Error("401", "invalid api key"))

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED
                verify(exactly = 1) { fixture.client.connect(any(), any(), any()) }
            }

            it("교체된 스트림의 뒤늦은 이벤트는 새 스트림을 안 죽인다") {
                val fixture = fixture()
                val events = fixture.connect()
                val stale = fixture.callback.captured
                fixture.reconnectTo()
                stale(SonioxRealtimeTranscriptionEvent.Closed(1011, ""))

                stale(SonioxRealtimeTranscriptionEvent.Closed(1011, ""))
                stale(SonioxRealtimeTranscriptionEvent.Error("500", "late"))

                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 0
            }

            // 「연속」은 재연결이 **연달아 실패**하는 것이다. 성공하면 상한이 초기화되므로
            // 이 케이스가 상한에 닿으려면 새 스트림을 못 여는 상태여야 한다.
            it("재연결이 연달아 실패해 상한을 넘으면 한 번만 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()
                every { fixture.client.connect(any(), any(), any()) } throws RuntimeException("provider down")

                repeat(4) {
                    fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Closed(1011, ""))
                }

                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 1
                verify(exactly = 1) { fixture.lifecycle.interrupt(any(), any()) }
            }

            // 업체 스트림 상한(APP-479)은 긴 회의라면 반드시 닿는다. 성공해도 카운터가 안
            // 돌아오면 긴 회의가 첫 번째가 아니라 **네 번째** 상한에서 죽는다.
            it("재연결에 성공하면 상한이 초기화되어 네 번째 재연결도 살아남는다") {
                val fixture = fixture()
                val events = fixture.connect()

                repeat(4) {
                    fixture.reconnectTo()
                    fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Closed(1011, ""))
                }

                verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Error>().size shouldBe 0
            }

            // **프로세스가 죽는 원인의 대부분은 배포다** (APP-416). flush 가 없으면 배포할 때마다
            // 각 세션의 마지막 30초가 사라지고, 그 자리는 나중에 UPLOAD 공백으로만 남는다 —
            // 소리가 없어진 것을 아무도 오류로 보지 않는다.
            it("종료 신호를 받으면 안 나간 버퍼를 마저 올린다") {
                val fixture = fixture(ingestOn = true)
                fixture.connect()
                fixture.audio(ByteArray(3_200))
                fixture.audio(ByteArray(3_200))
                // 30초 간격을 안 넘겼으니 아직 아무것도 안 나갔다
                fixture.order.none { it.startsWith("ingest:") } shouldBe true

                fixture.handler.flushOnShutdown()

                // 두 조각이 오브젝트 하나로 합쳐 나가고, 올라간 뒤에야 ACK 가 따라붙는다
                fixture.order.filter { it.startsWith("ingest:") } shouldContainExactly listOf("ingest:6400")
                fixture.order.last() shouldBe "Ack"
            }

            it("다른 인스턴스가 종료한 뒤 첫 프레임을 업체와 버퍼에 보내지 않는다") {
                val fixture = fixture(ingestOn = true)
                val events = fixture.connect()
                fixture.audio(ByteArray(3_200))
                every { fixture.lifecycle.isActive(sessionId) } returns false

                fixture.audio(ByteArray(3_200))

                verify(exactly = 1) { fixture.connection.sendAudio(any()) }
                fixture.order.filter { it.startsWith("ingest:") } shouldBe listOf("ingest:3200")
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            // **「보냈다」와 「내구 저장했다」는 다르다.** 못 올린 구간을 ACK 하면 브라우저가 그
            // 조각을 버리고, 그러면 그 소리의 유일한 사본이 사라진다.
            it("적재가 실패하면 ACK 를 안 보낸다") {
                val fixture = fixture(ingestOn = true)
                val events = fixture.connect()
                every { fixture.ingest.ingest(any(), any(), any(), any()) } returns null
                fixture.audio(ByteArray(3_200))

                fixture.handler.flushOnShutdown()

                events.filterIsInstance<TranscriptionStreamEvent.Ack>() shouldHaveSize 0
            }

            it("같은 세션의 두 번째 연결을 거부한다") {
                val fixture = fixture()
                fixture.connect()

                shouldThrow<DuplicateTranscriptionConnectionException> { fixture.connect() }
            }

            it("연결되지 않은 세션의 audio·stop 을 거절한다") {
                val fixture = fixture()

                shouldThrow<TranscriptionSessionNotActiveException> { fixture.audio() }
                shouldThrow<TranscriptionSessionNotActiveException> { fixture.handler.stop(sessionId, 0) }
            }
        }

        describe("망이 끊겨 소리가 안 갈 때") {
            // 업체는 오디오도 keepalive 도 20초 넘게 안 오면 연결을 닫는다. 브라우저 망이
            // 끊기면 우리 쪽 연결은 멀쩡한데 보낼 소리만 없어져, 안 보내면 세션이 죽는다
            it("업체 연결을 붙잡는다") {
                val fixture = fixture(keepaliveIdleAfter = Duration.ZERO)
                fixture.connect()

                fixture.handler.sendKeepalives()

                verify(exactly = 1) { fixture.connection.keepalive() }
            }

            it("소리가 계속 오는 동안에는 안 보낸다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.sendKeepalives()

                verify(exactly = 0) { fixture.connection.keepalive() }
            }

            // 재연결은 lock 을 최대 connectTimeout 만큼 잡는다. keepalive 가 그 lock 에 줄을 서면
            // 한 세션의 재연결이 다른 모든 세션의 keepalive 를 멈춰 업체가 그쪽 연결을 닫는다
            it("재연결 중인 세션의 lock 에 줄 서지 않고 다른 세션에 보낸다") {
                val fixture = fixture(keepaliveIdleAfter = Duration.ZERO)
                fixture.connect()
                val otherSessionId = "0HZX2K7M9Q4AC"
                every { fixture.lifecycle.requireConnectable(userId, otherSessionId) } returns noteId
                every { fixture.lifecycle.activate(userId, otherSessionId) } returns
                    ActivatedTranscriptionSession(otherSessionId, noteOffsetMs = 0)
                val otherConnection = mockk<SonioxRealtimeTranscriptionConnection>(relaxed = true)
                every { fixture.client.connect(any(), any(), capture(fixture.callback)) } returns otherConnection
                fixture.handler.connect(userId, otherSessionId) {}
                val reconnecting = CountDownLatch(1)
                val release = CountDownLatch(1)
                every { fixture.client.connect(any(), any(), any()) } answers {
                    reconnecting.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    mockk(relaxed = true)
                }
                // **전용 스레드 둘을 쓴다.** `CompletableFuture.runAsync` 의 기본 풀(공용 ForkJoinPool)은
                // 코어가 둘인 CI 러너에서 병렬도가 1 이라, 아래 재연결이 그 하나를 10초 점유하면
                // keepalive 가 시작조차 못 하고 시한을 넘긴다 — 줄을 서서가 아니라 못 떠서 빨개진다.
                val threads = Executors.newFixedThreadPool(2)
                val reconnect = CompletableFuture.runAsync({
                    fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Closed(1011, "upstream"))
                }, threads)
                reconnecting.await(10, TimeUnit.SECONDS) shouldBe true

                try {
                    // 줄을 서면 위 `release` 가 풀릴 때까지(10초) 멈춘다. 그보다 짧고, 느린 CI 에서도
                    // 정상 경로가 넘지 않을 만큼은 긴 값이어야 한다.
                    CompletableFuture.runAsync({ fixture.handler.sendKeepalives() }, threads)
                        .get(5, TimeUnit.SECONDS)
                } finally {
                    release.countDown()
                    reconnect.get(10, TimeUnit.SECONDS)
                    threads.shutdownNow()
                }

                verify(exactly = 1) { fixture.connection.keepalive() }
                verify(exactly = 0) { otherConnection.keepalive() }
            }

            // 업체가 **스트림 전체 길이로 과금한다.** 끊긴 회의를 영영 붙잡으면 돈만 나간다
            it("너무 오래 조용하면 그만 보낸다") {
                val fixture = fixture(keepaliveIdleAfter = Duration.ZERO, keepaliveMaxIdle = Duration.ZERO)
                fixture.connect()

                fixture.handler.sendKeepalives()

                verify(exactly = 0) { fixture.connection.keepalive() }
            }
        }

        describe("실패로 끝날 때") {
            // 실패 경로에만 배수구가 없어 버퍼의 최대 30초가 사라지고 있었다
            it("안 나간 버퍼를 마저 올린다") {
                val fixture = fixture(ingestOn = true)
                fixture.connect()
                fixture.audio(ByteArray(3_200))

                fixture.callback.captured(
                    SonioxRealtimeTranscriptionEvent.Error("401", "invalid", "unauthorized"),
                )

                fixture.order.filter { it.startsWith("ingest:") } shouldBe listOf("ingest:3200")
            }

            // 「업체가 보냈나」가 아니라 「다시 열면 답이 달라지나」로 가른다
            it("다시 열면 답이 달라지는 오류는 세션을 안 죽인다") {
                listOf("request_timeout", "max_duration_reached", "service_unavailable").forEach { type ->
                    val fixture = fixture()
                    fixture.connect()
                    fixture.reconnectTo()

                    fixture.callback.captured(SonioxRealtimeTranscriptionEvent.Error("408", "timeout", type))

                    withClue(type) { verify(exactly = 0) { fixture.lifecycle.interrupt(any(), any()) } }
                }
            }

            it("다시 열어도 같은 답이 오는 오류는 중단한다") {
                val fixture = fixture()
                val events = fixture.connect()

                fixture.callback.captured(
                    SonioxRealtimeTranscriptionEvent.Error("401", "invalid", "unauthorized"),
                )

                (events.last() as TranscriptionStreamEvent.Error).code shouldBe
                    TranscriptionStreamEvent.Code.STT_TRANSCRIPTION_FAILED
            }
        }
    }) {
    class Fixture(
        val handler: TranscriptionStreamHandler,
        val lifecycle: TranscriptionSessionLifecycleHandler,
        val persistence: PersistTranscriptSegmentHandler,
        val client: SonioxRealtimeTranscriptionClient,
        val connection: SonioxRealtimeTranscriptionConnection,
        val eventPublisher: ApplicationEventPublisher,
        val ingest: AudioIngestHandler,
        val callback: io.mockk.CapturingSlot<(SonioxRealtimeTranscriptionEvent) -> Unit>,
        val order: MutableList<String>,
    ) {
        var nextChunkSeq = 0
        var nextCaptureSamples = 0L
    }

    companion object {
        private fun properties(
            drainTimeout: Duration,
            keepaliveIdleAfter: Duration = Duration.ofSeconds(8),
            keepaliveMaxIdle: Duration = Duration.ofMinutes(5),
        ) = TranscriptionProperties(
            readyTimeout = Duration.ofMinutes(1),
            websocket = TranscriptionProperties.WebSocketProperties(
                DataSize.ofMegabytes(1),
                DataSize.ofKilobytes(16),
                Duration.ofMinutes(1),
                Duration.ofSeconds(5),
                DataSize.ofMegabytes(1),
            ),
            watchdog = TranscriptionProperties.WatchdogProperties(
                interval = Duration.ofMinutes(1),
                staleAfter = Duration.ofMinutes(5),
            ),
            soniox = TranscriptionProperties.SonioxProperties(
                apiKey = "test-key",
                endpoint = URI("wss://stt-rt.soniox.com/transcribe-websocket"),
                model = "stt-rt-v5",
                connectTimeout = Duration.ofSeconds(5),
                finalDrainTimeout = drainTimeout,
                keepalive = TranscriptionProperties.KeepaliveProperties(
                    interval = Duration.ofSeconds(3),
                    idleAfter = keepaliveIdleAfter,
                    maxIdle = keepaliveMaxIdle,
                ),
                endpointDetection = TranscriptionProperties.EndpointDetectionProperties(
                    latencyAdjustmentLevel = 1,
                    sensitivity = 0.3,
                    maxDelay = Duration.ofMillis(1_500),
                ),
            ),
            audio = TranscriptionProperties.AudioProperties(
                bucket = "",
                region = "ap-northeast-2",
                flushInterval = Duration.ofSeconds(30),
                bufferLimit = DataSize.ofMegabytes(5),
                captureJumpThreshold = Duration.ofMillis(200),
            ),
        )
    }
}
