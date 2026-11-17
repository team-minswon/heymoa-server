package com.heymoa.transcription.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.NoteWriteHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import java.time.Instant

class SettleTimedOutMeetingAudioHandlerTest :
    DescribeSpec({
        val deadline = Instant.parse("2026-09-29T00:00:00Z")

        it("회의 종료 뒤 스트림 봉인이 안 와 정산이 봉인하면 settle_timeout 이다") {
            val note = mockk<Note>(relaxed = true) {
                every { meetingStatus } returns MeetingStatus.ENDED
                every { projectId } returns "P"
            }
            val session = mockk<TranscriptionSession>(relaxed = true) {
                every { noteId } returns "N"
                every { status } returns TranscriptionSessionStatus.INTERRUPTED
                every { startedAt } returns deadline.minusSeconds(600)
                every { endedAt } returns deadline.minusSeconds(60)
                every { audioSamples } returns null
                every { captureOriginSamples } returns 0L
                every { noteOffsetMs } returns null
            }
            val notes = mockk<NoteRepository> {
                every { findByIdForUpdate("N") } returns note
                every { save(any()) } answers { firstArg() }
            }
            val handler = SettleTimedOutMeetingAudioHandler(
                notes,
                NoteWriteHandler(notes),
                mockk<TranscriptionSessionRepository> {
                    every { findByIdForUpdate("S") } returns session
                    every { save(any()) } answers { firstArg() }
                },
                mockk<AudioObjectRepository> {
                    every { findAllBySessionId("S") } returns emptyList()
                    every { existsByNoteId("N") } returns false
                },
                mockk(relaxed = true),
                TranscriptionMetrics(),
                mockk<TranscriptSegmentRepository> { every { maxEndedAtMs("S") } returns null },
                mockk(relaxed = true),
            )

            MeterCapture().use { meters ->
                handler.settle("N", "S", deadline)

                meters.counter("transcription.session.sealed", "seal", "TRUNCATED", "cause", "settle_timeout") shouldBe
                    1.0
            }
        }
    })
