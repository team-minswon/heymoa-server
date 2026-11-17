package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.NoteWriteHandler
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.application.TestTraffic
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.CompleteResult
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class TranscriptionSessionLifecycleHandlerTest :
    DescribeSpec({
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val repository = mockk<TranscriptionSessionRepository> { every { save(any()) } answers { firstArg() } }
        val noteAccessHandler = mockk<NoteAccessHandler>()
        val noteRepository = mockk<NoteRepository> { every { save(any()) } answers { firstArg() } }
        val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)
        val audioObjectRepository = mockk<AudioObjectRepository>()
        val segmentRepository = mockk<TranscriptSegmentRepository> { every { maxEndedAtMs(any()) } returns null }
        val interruptHandler = InterruptOpenTranscriptionSessionHandler(
            repository,
            NoteWriteHandler(noteRepository),
            audioObjectRepository,
            eventPublisher,
            segmentRepository,
            TranscriptionMetrics(),
            mockk(relaxed = true),
            mockk<NoteQueryDao> {
                every { findTimingSnapshotByNoteId(any()) } returns NoteTimingSnapshot(null, 60_000, null)
            },
            mockk(relaxed = true),
        )
        val handler = TranscriptionSessionLifecycleHandler(
            repository,
            noteAccessHandler,
            Clock.fixed(now, ZoneOffset.UTC),
            eventPublisher,
            noteRepository,
            NoteWriteHandler(noteRepository),
            audioObjectRepository,
            segmentRepository,
            TranscriptionMetrics(),
            mockk(relaxed = true),
            interruptHandler,
            mockk(relaxed = true),
            mockk(relaxed = true),
        )
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AC"

        fun inProgressNote(): Note = mockk(relaxed = true) {
            every { meetingStatus } returns MeetingStatus.IN_PROGRESS
        }

        beforeTest { clearMocks(eventPublisher, repository, noteAccessHandler, noteRepository, answers = false) }

        describe("READY 세션에 부착하면") {
            it("만료된 READY를 중단하고 활성화 불가로 처리한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns noteId
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { startedByUserId } returns userId
                    every { status } returns TranscriptionSessionStatus.READY
                    every { isReadyExpired(now) } returns true
                    every { recordedDurationMsAt(now) } returns 0
                    every { leaseHeld(now) } returns false
                    every { interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) } just Runs
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                val note = mockk<Note>(relaxUnitFun = true) {
                    every { id } returns noteId
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                    every { meetingStartedAt } returns now
                    every { displayStartedAt } returns now
                    every { projectId } returns "P-TEST"
                }
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns note

                shouldThrow<TranscriptionSessionNotActiveException> {
                    handler.attach(userId, sessionId, null)
                }

                verify { session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) }
                verify(exactly = 1) { note.pauseMeeting() }
                val stopped = slot<NoteRecordingStoppedEvent>()
                verify(exactly = 1) { eventPublisher.publishEvent(capture(stopped)) }
                stopped.captured.transcriptionSessionId shouldBe sessionId
                stopped.captured.activeSessionStartedAt shouldBe null
                stopped.captured.recordedDurationMs shouldBe 60_000
            }

            it("회의가 이미 종료된 노트의 세션은 부착을 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { startedByUserId } returns userId
                    every { this@mockk.noteId } returns noteId
                    every { status } returns TranscriptionSessionStatus.READY
                }
                val endedNote = mockk<Note> {
                    every { meetingStatus } returns MeetingStatus.ENDED
                    every { meetingStartedById } returns userId
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns endedNote

                shouldThrow<MeetingAlreadyEndedException> {
                    handler.attach(userId, sessionId, null)
                }

                verify(exactly = 0) {
                    session.activate(any(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }

            it("세션 소유자가 아니면 부착을 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns noteId
                    every { startedByUserId } returns "0HZX2K7M9Q4AZ"
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns mockk()

                shouldThrow<NotSessionOwnerException> {
                    handler.attach(userId, sessionId, null)
                }

                verify(exactly = 0) {
                    session.activate(any(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }
        }

        describe("중지 마무리 경계") {
            it("중지를 접수하면 마지막 번호를 저장하고 재부착으로 에포크를 올리지 않는다") {
                val session = TranscriptionSession.create(noteId, userId, now.plusSeconds(60)).also {
                    it.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                    it.attach("client", now)
                }
                val note = inProgressNote()
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns note
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns note
                every { audioObjectRepository.findAllBySessionId(sessionId) } returns emptyList()
                val epoch = session.ownerEpoch

                handler.beginStop(sessionId, epoch, 12) shouldBe true
                val attached = handler.attach(userId, sessionId, "client")

                session.finalChunkSeq shouldBe 12
                attached.stopping shouldBe true
                session.ownerEpoch shouldBe epoch
                handler.beginStop(sessionId, epoch - 1, 12) shouldBe false
                handler.beginStop(sessionId, epoch, 13) shouldBe false
            }
        }

        describe("세션이 없으면") {
            it("부착은 세션 없음 예외를 던진다") {
                every { repository.findNoteIdById(sessionId) } returns null
                shouldThrow<TranscriptionSessionNotFoundException> { handler.attach(userId, sessionId, null) }
            }

            it("완료는 세션 없음 예외를 던진다") {
                every { repository.findNoteIdById(sessionId) } returns null
                shouldThrow<TranscriptionSessionNotFoundException> { handler.complete(sessionId, 1) }
            }

            it("중단은 조용히 반환한다") {
                every { repository.findNoteIdById(sessionId) } returns null
                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)
            }
        }

        describe("세션을 완료하거나 중단하면") {
            it("ACTIVE가 아닌 세션 완료를 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.READY
                    every { this@mockk.noteId } returns noteId
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                shouldThrow<TranscriptionSessionNotActiveException> { handler.complete(sessionId, 1) }

                verify(exactly = 0) { session.complete(any()) }
            }

            it("ACTIVE 세션만 완료한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { ownerEpoch } returns 1
                    every { complete(now) } just Runs
                    every { recordedDurationMsAt(now) } returns 0
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { this@mockk.noteId } returns noteId
                    every { readyExpiresAt } returns now.plusSeconds(1)
                    every { startedAt } returns now
                    every { endedAt } returns now
                    every { endReason } returns null
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                val note = inProgressNote()
                every { noteRepository.findByIdForUpdate(noteId) } returns note

                handler.complete(sessionId, 1) shouldBe CompleteResult.COMPLETED

                verify { session.complete(now) }
                verify(exactly = 1) { note.pauseMeeting() }
                val stopped = slot<NoteRecordingStoppedEvent>()
                verify(exactly = 1) { eventPublisher.publishEvent(capture(stopped)) }
                stopped.captured.noteId shouldBe noteId
                stopped.captured.transcriptionSessionId shouldBe sessionId
                stopped.captured.activeSessionStartedAt shouldBe null
            }

            it("다른 부착이 주인이면 완료하지 않는다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { ownerEpoch } returns 2
                    every { this@mockk.noteId } returns noteId
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.complete(sessionId, 1) shouldBe CompleteResult.SUPERSEDED

                verify(exactly = 0) { session.complete(any()) }
                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("ACTIVE 세션을 중단하면 녹음 종료 이벤트를 발행한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { this@mockk.noteId } returns noteId
                    every { interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, now) } just Runs
                    every { recordedDurationMsAt(now) } returns 0
                    every { startedByUserId } returns userId
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                val note = inProgressNote()
                every { noteRepository.findByIdForUpdate(noteId) } returns note

                handler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED) shouldBe true

                verify(exactly = 1) { note.pauseMeeting() }
                val interrupted = slot<NoteRecordingStoppedEvent>()
                verify(exactly = 1) { eventPublisher.publishEvent(capture(interrupted)) }
                interrupted.captured.noteId shouldBe noteId
                interrupted.captured.transcriptionSessionId shouldBe sessionId
            }

            it("주인이 아닌 에포크의 중단은 세션을 그대로 둔다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { this@mockk.noteId } returns noteId
                    every { ownerEpoch } returns 2
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR, epoch = 1) shouldBe
                    false

                verify(exactly = 0) { session.interrupt(any(), any()) }
                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("READY 세션을 중단하면 회의만 중지하고 녹음 종료 이벤트는 안 보낸다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.READY
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { this@mockk.noteId } returns noteId
                    every { interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) } just Runs
                }
                val note = inProgressNote()
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns note

                handler.interrupt(sessionId, TranscriptionSessionEndReason.READY_TIMEOUT)

                verify(exactly = 1) { session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) }
                verify(exactly = 1) { note.pauseMeeting() }
                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("이미 끝난 세션 중단은 멱등 처리한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.COMPLETED
                    every { this@mockk.noteId } returns noteId
                    every { id } returns sessionId
                    every { audioSamples } returns null
                    every { readyExpiresAt } returns now.plusSeconds(1)
                    every { startedAt } returns now
                    every { endedAt } returns now
                    every { endReason } returns null
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) shouldBe false

                verify(exactly = 0) { session.interrupt(any(), any()) }
            }

            it("이미 끝난 세션 완료는 바꾼 것이 없다고 알린다") {
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns mockk {
                    every { status } returns TranscriptionSessionStatus.INTERRUPTED
                    every { this@mockk.noteId } returns noteId
                }
                val resumed = inProgressNote()
                every { noteRepository.findByIdForUpdate(noteId) } returns resumed

                handler.complete(sessionId, 1) shouldBe CompleteResult.ALREADY_CLOSED

                verify(exactly = 0) { resumed.pauseMeeting() }
            }

            it("종료된 회의의 늦은 중단 콜백은 세션과 회의를 변경하지 않는다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { this@mockk.noteId } returns noteId
                }
                val ended = mockk<Note> { every { meetingStatus } returns MeetingStatus.ENDED }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns ended

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) shouldBe false

                verify(exactly = 0) { session.interrupt(any(), any()) }
                verify(exactly = 0) { ended.pauseMeeting() }
                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }
        }

        describe("봉인은") {
            fun stored(first: Int, last: Int) = AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = first,
                s3Key = "1-$first.pcm",
                bytes = (last - first + 1) * 3_200L,
                checksum = "c",
                firstChunkSeq = first,
                lastChunkSeq = last,
                captureStartSamples = first * 1_600L,
                epoch = 1,
            )

            it("받은 최대가 아니라 앞에서부터 빈칸 없이 저장된 끝이 마지막 조각에 닿아야 COMPLETE 다") {
                val note = inProgressNote()
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { noteRepository.findByIdForUpdate(noteId) } returns note
                every { repository.findByIdForUpdate(sessionId) } returns mockk(relaxed = true) {
                    every { audioSamples } returns null
                }
                every { audioObjectRepository.findAllBySessionId(sessionId) } returns listOf(stored(0, 0), stored(2, 2))

                handler.sealAudio(
                    sessionId,
                    finalChunkSeq = 2,
                    durableThroughSeq = 0,
                    captureSpanHint = 0,
                    cause = SealCause.STOPPED,
                )

                verify { note.seal(RecordingSeal.TRUNCATED) }
            }

            it("세션을 처음 봉인할 때 판정과 번호가 빈 소리를 한 번만 센다") {
                MeterCapture().use { meters ->
                    var sealedSamples: Long? = null
                    every { repository.findNoteIdById(sessionId) } returns noteId
                    every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()
                    every { repository.findByIdForUpdate(sessionId) } returns mockk(relaxed = true) {
                        every { audioSamples } answers { sealedSamples }
                        every { captureOriginSamples } returns 0L
                        every { recordAudio(any(), any()) } answers { sealedSamples = firstArg() }
                    }
                    every { audioObjectRepository.findAllBySessionId(sessionId) } returns
                        listOf(stored(0, 0), stored(2, 2))

                    repeat(2) {
                        handler.sealAudio(
                            sessionId,
                            finalChunkSeq = 2,
                            durableThroughSeq = 0,
                            captureSpanHint = 3 * 1_600,
                            cause = SealCause.STOPPED,
                        )
                    }

                    meters.counter("transcription.session.sealed", "seal", "TRUNCATED") shouldBe 1.0
                    meters.counter("transcription.session.sealed", "seal", "COMPLETE") shouldBe 0.0
                    meters.counter("transcription.audio.lost") shouldBe 100.0
                }
            }

            describe("까닭은") {
                fun sealOnce(finalChunkSeq: Int?, cause: SealCause, meters: MeterCapture): Map<String, Double> {
                    every { repository.findNoteIdById(sessionId) } returns noteId
                    every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()
                    every { repository.findByIdForUpdate(sessionId) } returns mockk(relaxed = true) {
                        every { audioSamples } returns null
                        every { captureOriginSamples } returns 0L
                    }
                    every { audioObjectRepository.findAllBySessionId(sessionId) } returns
                        listOf(stored(0, 0), stored(2, 2))
                    handler.sealAudio(sessionId, finalChunkSeq, 0, 3 * 1_600, cause = cause)
                    return SealCause.entries.associate {
                        "${it.seal}/${it.wire}" to
                            meters.counter("transcription.session.sealed", "seal", it.seal.name, "cause", it.wire)
                    }.filterValues { it > 0 }
                }

                it("stop 이 마지막 조각까지 받았으면 stopped 다") {
                    MeterCapture().use { meters ->
                        sealOnce(finalChunkSeq = 0, SealCause.STOPPED, meters) shouldBe mapOf("COMPLETE/stopped" to 1.0)
                    }
                }

                it("stop 을 받았는데 마지막 조각까지 못 받았으면 stop_incomplete 다") {
                    MeterCapture().use { meters ->
                        sealOnce(finalChunkSeq = 2, SealCause.STOPPED, meters) shouldBe
                            mapOf("TRUNCATED/stop_incomplete" to 1.0)
                    }
                }

                it("stop 없이 닫힌 세션은 부른 쪽이 준 까닭 그대로다") {
                    MeterCapture().use { meters ->
                        sealOnce(finalChunkSeq = null, SealCause.ABANDONED, meters) shouldBe
                            mapOf("TRUNCATED/abandoned" to 1.0)
                    }
                }
            }
        }

        it("시험 워크스페이스의 회의에 붙으면 부착이 traffic=test 를 든다") {
            val projects = mockk<com.heymoa.shared.application.ProjectReader> {
                every { findById("P-TEST") } returns mockk { every { workspaceId } returns "W-TEST" }
            }
            val tested = TranscriptionSessionLifecycleHandler(
                repository,
                noteAccessHandler,
                Clock.fixed(now, ZoneOffset.UTC),
                eventPublisher,
                noteRepository,
                NoteWriteHandler(noteRepository),
                audioObjectRepository,
                segmentRepository,
                TranscriptionMetrics(TestTraffic(setOf("W-TEST")), projects),
                mockk(relaxed = true),
                interruptHandler,
                mockk(relaxed = true),
                mockk(relaxed = true),
            )
            every { repository.findNoteIdById(sessionId) } returns noteId
            every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns inProgressNote().also {
                every { it.projectId } returns "P-TEST"
            }
            every { repository.findByIdForUpdate(sessionId) } returns mockk(relaxed = true) {
                every { startedByUserId } returns userId
                every { status } returns TranscriptionSessionStatus.ACTIVE
                every { heldByAnotherDevice(any(), any()) } returns false
                every { handoverFromEpoch } returns null
                every { finalChunkSeq } returns null
                every { captureOriginSamples } returns 0L
            }
            every { audioObjectRepository.findAllBySessionId(sessionId) } returns emptyList()

            tested.attach(userId, sessionId, null).traffic shouldBe Traffic.TEST
        }

        describe("락 재조회 사이에 대상이 사라지면") {
            it("부착은 세션 없음 예외를 던진다") {
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns null
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns mockk {
                    every { meetingStartedById } returns userId
                }

                shouldThrow<TranscriptionSessionNotFoundException> { handler.attach(userId, sessionId, null) }
            }

            it("완료는 세션 없음 예외를 던진다") {
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns null
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                shouldThrow<TranscriptionSessionNotFoundException> { handler.complete(sessionId, 1) }
            }

            it("완료는 노트가 사라져도 세션 없음 예외를 던진다") {
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { noteRepository.findByIdForUpdate(noteId) } returns null

                shouldThrow<TranscriptionSessionNotFoundException> { handler.complete(sessionId, 1) }
            }

            it("중단은 세션이 사라지면 조용히 반환한다") {
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns null
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)

                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("중단은 노트가 사라지면 조용히 반환한다") {
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { noteRepository.findByIdForUpdate(noteId) } returns null

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)

                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }
        }
    })
