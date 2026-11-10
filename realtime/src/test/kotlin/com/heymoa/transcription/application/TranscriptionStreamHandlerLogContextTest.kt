package com.heymoa.transcription.application

import com.heymoa.shared.application.LogContext
import com.heymoa.support.log.StackLogCapture
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import io.kotest.matchers.shouldBe
import io.mockk.every
import org.slf4j.MDC

/**
 * 운영 Loki 는 MDC 를 structured metadata 로 받는다. 전사 런타임의 줄은 대부분 sessionId 만 적어, 스레드가 noteId 를 싣지 않으면
 * 한 노트의 타임라인(`| noteId="…"`)에서 빠진다(APP-1537).
 */
internal class TranscriptionStreamHandlerLogContextTest :
    TranscriptionStreamHandlerSpec({
        fun StackLogCapture.mdcOf(event: String) = events
            .firstOrNull { it.formattedMessage.startsWith("$event: sessionId=$sessionId") }?.mdcPropertyMap

        describe("세션을 위해 도는 스레드의 줄은") {
            it("적재 스레드가 멈춘 줄에 noteId 와 userId 가 실린다") {
                val fixture = fixture()
                every { fixture.ingest.put(noteId, sessionId, any(), any()) } throws IllegalStateException("s3 down")

                StackLogCapture(DurableAudioWriter::class).use { logs ->
                    fixture.attach()
                    fixture.frame(0)
                    eventually { logs.mdcOf("오디오 적재 스레드가 예기치 않게 멈췄습니다") != null }

                    logs.mdcOf("오디오 적재 스레드가 예기치 않게 멈췄습니다") shouldBe
                        mapOf(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId)
                }
                fixture.handler.detach(sessionId, "socket-1")
            }

            // 리스는 스케줄러 스레드 하나가 부착 여럿을 훑는다. 부착 하나를 다루는 동안만 싣고 되돌려야 다음 부착 줄에 남의 노트가 안 붙는다
            it("리스 갱신 실패 줄에 그 부착의 noteId 가 실리고 훑은 뒤에는 남지 않는다") {
                val fixture = fixture()
                val sink = fixture.attach()
                every { fixture.lifecycle.renewLease(sessionId, 1) } throws
                    org.springframework.dao.DataAccessResourceFailureException("db down")

                StackLogCapture(TranscriptionStreamHandler::class).use { logs ->
                    fixture.handler.renewLeases()

                    logs.mdcOf("전사 리스 갱신 실패") shouldBe
                        mapOf(LogContext.NOTE_ID to noteId, LogContext.USER_ID to userId)
                    MDC.get(LogContext.NOTE_ID) shouldBe null
                }
                sink.all<TranscriptionStreamEvent.Superseded>().size shouldBe 0
                fixture.handler.detach(sessionId, "socket-1")
            }
        }
    })
