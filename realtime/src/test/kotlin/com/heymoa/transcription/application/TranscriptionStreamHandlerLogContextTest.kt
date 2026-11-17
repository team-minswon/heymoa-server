package com.heymoa.transcription.application

import com.heymoa.shared.application.LogContext
import com.heymoa.support.log.StackLogCapture
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import io.kotest.matchers.shouldBe
import io.mockk.every
import org.slf4j.MDC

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
