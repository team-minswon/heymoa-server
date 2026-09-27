package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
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
        val repository = mockk<TranscriptionSessionRepository>()
        val noteAccessHandler = mockk<NoteAccessHandler>()
        val noteRepository = mockk<NoteRepository>()
        val eventPublisher = mockk<ApplicationEventPublisher>(relaxed = true)
        val audioObjectRepository = mockk<AudioObjectRepository>()
        val segmentRepository = mockk<TranscriptSegmentRepository> { every { maxEndedAtMs(any()) } returns null }
        val handler = TranscriptionSessionLifecycleHandler(
            repository,
            noteAccessHandler,
            Clock.fixed(now, ZoneOffset.UTC),
            eventPublisher,
            noteRepository,
            audioObjectRepository,
            segmentRepository,
        )
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AC"

        fun inProgressNote(): Note = mockk(relaxed = true) {
            every { meetingStatus } returns MeetingStatus.IN_PROGRESS
        }

        // 공유 mock의 **호출 기록**을 테스트 사이에 지운다(answers는 남긴다). eventPublisher만
        // 지우면 repository·noteAccessHandler의 호출이 누적돼 verify(exactly = 1)이 선언 순서에
        // 따라 깨진다 — 실제로 새 블록을 추가하며 그렇게 됐고 리뷰가 짚었다.
        beforeTest { clearMocks(eventPublisher, repository, noteAccessHandler, noteRepository, answers = false) }

        describe("READY 세션에 부착하면") {
            it("노트 접근을 확인한 뒤 활성화하고 첫 에포크를 받는다") {
                val session = mockk<TranscriptionSession> {
                    every { id } returns sessionId
                    every { startedByUserId } returns userId
                    every { this@mockk.noteId } returns noteId
                    every { status } returns TranscriptionSessionStatus.READY
                    every { isReadyExpired(now) } returns false
                    every { activate(now, 0, 16_000, 1) } just Runs
                    every { attach(null, now) } just Runs
                    every { ownerEpoch } returns 1
                    // 활성화 결과가 회의 축 원점을 싣는다 — 스트림 원점이 그 위에 선다 (APP-417)
                    every { noteOffsetMs } returns 0
                    every { startedAt } returns now
                    every { captureOriginSamples } returns null
                }
                every { repository.sumEndedDurationMs(noteId) } returns 0
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { audioObjectRepository.findAllBySessionId(sessionId) } returns emptyList()
                every { audioObjectRepository.captureOriginSamples(sessionId) } returns null
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns
                    mockk(relaxUnitFun = true) {
                        every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                        every { meetingStartedAt } returns now
                    }

                val attached = handler.attach(userId, sessionId, null)

                attached.epoch shouldBe 1
                attached.durableThroughSeq shouldBe -1
                verify(exactly = 1) { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) }
                verify(exactly = 1) {
                    session.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
                // **이벤트가 회의 상태를 같이 싣는다.** 값 자체는 노트·세션에서 그대로 오므로
                // 여기서는 어떤 이벤트가 어떤 식별자로 나갔는지만 본다.
                val started = slot<NoteRecordingStartedEvent>()
                verify(exactly = 1) { eventPublisher.publishEvent(capture(started)) }
                started.captured.noteId shouldBe noteId
                started.captured.transcriptionSessionId shouldBe sessionId
                started.captured.meetingStatus shouldBe MeetingStatus.IN_PROGRESS
                started.captured.activeSessionStartedAt shouldBe now
            }

            it("만료된 READY를 중단하고 활성화 불가로 처리한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns noteId
                    every { id } returns sessionId
                    every { startedByUserId } returns userId
                    every { status } returns TranscriptionSessionStatus.READY
                    every { isReadyExpired(now) } returns true
                    every { recordedDurationMsAt(now) } returns 0
                    every { interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) } just Runs
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns
                    mockk(relaxUnitFun = true) {
                        every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                        every { meetingStartedAt } returns now
                    }

                shouldThrow<TranscriptionSessionNotActiveException> {
                    handler.attach(userId, sessionId, null)
                }

                verify { session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) }
            }

            it("회의가 이미 종료된 노트의 세션은 부착을 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { id } returns sessionId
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

            // 근거는 노트의 회의 시작자가 아니라 **이 세션의 소유자**다. 남의 마이크를 못 끄는 것만이 진짜 제약이다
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
                    every { this@mockk.noteId } returns noteId
                    every { readyExpiresAt } returns now.plusSeconds(1)
                    every { startedAt } returns now
                    every { endedAt } returns now
                    every { endReason } returns null
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.complete(sessionId, 1) shouldBe true

                verify { session.complete(now) }
                val stopped = slot<NoteRecordingStoppedEvent>()
                verify(exactly = 1) { eventPublisher.publishEvent(capture(stopped)) }
                stopped.captured.noteId shouldBe noteId
                stopped.captured.transcriptionSessionId shouldBe sessionId
                // 방금 닫았다 — 열린 세션이 없다.
                stopped.captured.activeSessionStartedAt shouldBe null
            }

            // 다른 인스턴스에 새로 붙은 부착이 있는데 옛 소켓에서 stop 이 오면, 새 부착의 못 올린 소리를 두고 끝난다
            it("다른 부착이 주인이면 완료하지 않는다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { ownerEpoch } returns 2
                    every { this@mockk.noteId } returns noteId
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.complete(sessionId, 1) shouldBe false

                verify(exactly = 0) { session.complete(any()) }
                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("ACTIVE 세션을 중단하면 녹음 종료 이벤트를 발행한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { id } returns sessionId
                    every { this@mockk.noteId } returns noteId
                    every { interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, now) } just Runs
                    every { recordedDurationMsAt(now) } returns 0
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

                val interrupted = slot<NoteRecordingStoppedEvent>()
                verify(exactly = 1) { eventPublisher.publishEvent(capture(interrupted)) }
                interrupted.captured.noteId shouldBe noteId
                interrupted.captured.transcriptionSessionId shouldBe sessionId
            }

            // codex astra #8. 밀려난 부착의 프로토콜 오류가 새 부착의 세션을 끊었다
            it("주인이 아닌 에포크의 중단은 세션을 그대로 둔다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { id } returns sessionId
                    every { this@mockk.noteId } returns noteId
                    every { ownerEpoch } returns 2
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR, epoch = 1)

                verify(exactly = 0) { session.interrupt(any(), any()) }
                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("READY 세션을 중단하면 회의만 중지하고 녹음 종료 이벤트는 안 보낸다") {
                // 녹음이 시작되지 않았으므로 "종료"를 알릴 대상이 없다. ACTIVE와 갈리는 자리다.
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.READY
                    every { id } returns sessionId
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
                    every { readyExpiresAt } returns now.plusSeconds(1)
                    every { startedAt } returns now
                    every { endedAt } returns now
                    every { endReason } returns null
                }
                every { repository.findNoteIdById(sessionId) } returns noteId
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)

                verify(exactly = 0) { session.interrupt(any(), any()) }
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

                handler.sealAudio(sessionId, finalChunkSeq = 2, durableThroughSeq = 0, captureSpanHint = 0)

                verify { note.seal(RecordingSeal.TRUNCATED) }
            }
        }

        describe("락 재조회 사이에 대상이 사라지면") {
            // 노트 id 는 락 없이 읽고 그다음 findByIdForUpdate로 다시 잡는다. 그 사이에
            // 동시 삭제가 들어오면 두 조회의 결과가 갈린다. 조용히 넘기면 NPE가 난다.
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
