package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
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
        val handler = TranscriptionSessionLifecycleHandler(
            repository,
            noteAccessHandler,
            Clock.fixed(now, ZoneOffset.UTC),
            eventPublisher,
            noteRepository,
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

        describe("세션 연결 가능성을 확인하면") {
            val connectUserId = "0HZX2K7M9Q4AD"
            val connectSessionId = "0HZX2K7M9Q4AE"
            val connectNoteId = "0HZX2K7M9Q4AF"

            it("노트 접근 권한과 READY 상태를 확인한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns connectNoteId
                    every { status } returns TranscriptionSessionStatus.READY
                }
                every { repository.findById(connectSessionId) } returns session
                every { noteAccessHandler.requireNoteMember(connectUserId, connectNoteId) } returns mockk {
                    every { meetingStartedById } returns connectUserId
                }

                handler.requireConnectable(connectUserId, connectSessionId)

                verify { noteAccessHandler.requireNoteMember(connectUserId, connectNoteId) }
            }

            it("READY가 아니면 연결을 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns connectNoteId
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                }
                every { repository.findById(connectSessionId) } returns session
                every { noteAccessHandler.requireNoteMember(connectUserId, connectNoteId) } returns mockk {
                    every { meetingStartedById } returns connectUserId
                }

                shouldThrow<TranscriptionSessionNotActiveException> {
                    handler.requireConnectable(connectUserId, connectSessionId)
                }
            }

            it("시작자가 아니면 연결을 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns connectNoteId
                    every { status } returns TranscriptionSessionStatus.READY
                }
                every { repository.findById(connectSessionId) } returns session
                every { noteAccessHandler.requireNoteMember(connectUserId, connectNoteId) } returns mockk {
                    every { meetingStartedById } returns "0HZX2K7M9Q4AZ"
                }

                shouldThrow<NotMeetingStarterException> {
                    handler.requireConnectable(connectUserId, connectSessionId)
                }
            }
        }

        describe("세션을 활성화하면") {
            it("노트 접근을 확인한 뒤 READY를 활성화한다") {
                val session = mockk<TranscriptionSession> {
                    every { id } returns sessionId
                    every { this@mockk.noteId } returns noteId
                    every { status } returns TranscriptionSessionStatus.READY
                    every { isReadyExpired(now) } returns false
                    every { activate(now, 0, 16_000, 1) } just Runs
                    // 활성화 결과가 회의 축 원점을 싣는다 — 스트림 원점이 그 위에 선다 (APP-417)
                    every { noteOffsetMs } returns 0
                }
                every { repository.sumEndedDurationMs(noteId) } returns 0
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns mockk {
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                    every { meetingStartedById } returns userId
                }

                handler.activate(userId, sessionId)

                verify(exactly = 1) { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) }
                verify(exactly = 1) {
                    session.activate(now, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
                verify(exactly = 1) {
                    eventPublisher.publishEvent(NoteRecordingStartedEvent(noteId, sessionId))
                }
            }

            it("만료된 READY를 중단하고 활성화 불가로 처리한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns noteId
                    every { status } returns TranscriptionSessionStatus.READY
                    every { isReadyExpired(now) } returns true
                    every { interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) } just Runs
                }
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns mockk {
                    every { meetingStatus } returns MeetingStatus.IN_PROGRESS
                    every { meetingStartedById } returns userId
                    every { pauseMeeting() } just Runs
                }

                shouldThrow<TranscriptionSessionNotActiveException> {
                    handler.activate(userId, sessionId)
                }

                verify { session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now) }
            }

            it("회의가 이미 종료된 노트의 세션은 활성화를 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { id } returns sessionId
                    every { this@mockk.noteId } returns noteId
                    every { status } returns TranscriptionSessionStatus.READY
                }
                val endedNote = mockk<Note> {
                    every { meetingStatus } returns MeetingStatus.ENDED
                    every { meetingStartedById } returns userId
                }
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns endedNote

                shouldThrow<TranscriptionSessionNotActiveException> {
                    handler.activate(userId, sessionId)
                }

                verify(exactly = 0) {
                    session.activate(any(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }

            it("시작자가 아니면 활성화를 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { this@mockk.noteId } returns noteId
                }
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns mockk {
                    every { meetingStartedById } returns "0HZX2K7M9Q4AZ"
                }

                shouldThrow<NotMeetingStarterException> {
                    handler.activate(userId, sessionId)
                }

                verify(exactly = 0) {
                    session.activate(any(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                }
            }
        }

        describe("세션이 없으면") {
            it("연결 확인은 세션 없음 예외를 던진다") {
                every { repository.findById(sessionId) } returns null
                shouldThrow<TranscriptionSessionNotFoundException> {
                    handler.requireConnectable(userId, sessionId)
                }
            }

            it("활성화는 세션 없음 예외를 던진다") {
                every { repository.findById(sessionId) } returns null
                shouldThrow<TranscriptionSessionNotFoundException> { handler.activate(userId, sessionId) }
            }

            it("완료는 세션 없음 예외를 던진다") {
                every { repository.findById(sessionId) } returns null
                shouldThrow<TranscriptionSessionNotFoundException> { handler.complete(sessionId) }
            }

            it("중단은 조용히 반환한다") {
                every { repository.findById(sessionId) } returns null
                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)
            }
        }

        describe("세션을 완료하거나 중단하면") {
            it("ACTIVE가 아닌 세션 완료를 거부한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.READY
                    every { this@mockk.noteId } returns noteId
                }
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                shouldThrow<TranscriptionSessionNotActiveException> { handler.complete(sessionId) }

                verify(exactly = 0) { session.complete(any()) }
            }

            it("ACTIVE 세션만 완료한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { complete(now) } just Runs
                    every { id } returns sessionId
                    every { this@mockk.noteId } returns noteId
                    every { readyExpiresAt } returns now.plusSeconds(1)
                    every { startedAt } returns now
                    every { endedAt } returns now
                    every { endReason } returns null
                }
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.complete(sessionId)

                verify { session.complete(now) }
                verify(exactly = 1) {
                    eventPublisher.publishEvent(NoteRecordingStoppedEvent(noteId, sessionId))
                }
            }

            it("ACTIVE 세션을 중단하면 녹음 종료 이벤트를 발행한다") {
                val session = mockk<TranscriptionSession> {
                    every { status } returns TranscriptionSessionStatus.ACTIVE
                    every { id } returns sessionId
                    every { this@mockk.noteId } returns noteId
                    every { interrupt(TranscriptionSessionEndReason.CLIENT_DISCONNECTED, now) } just Runs
                }
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED)

                verify(exactly = 1) {
                    eventPublisher.publishEvent(NoteRecordingStoppedEvent(noteId, sessionId))
                }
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
                every { repository.findById(sessionId) } returns session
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
                every { repository.findById(sessionId) } returns session
                every { repository.findByIdForUpdate(sessionId) } returns session
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)

                verify(exactly = 0) { session.interrupt(any(), any()) }
            }
        }

        describe("락 재조회 사이에 대상이 사라지면") {
            // snapshot은 락 없이 읽고 그다음 findByIdForUpdate로 다시 잡는다. 그 사이에
            // 동시 삭제가 들어오면 두 조회의 결과가 갈린다. 조용히 넘기면 NPE가 난다.
            it("활성화는 세션 없음 예외를 던진다") {
                val snapshot = mockk<TranscriptionSession> { every { this@mockk.noteId } returns noteId }
                every { repository.findById(sessionId) } returns snapshot
                every { repository.findByIdForUpdate(sessionId) } returns null
                every { noteAccessHandler.requireNoteMemberForUpdate(userId, noteId) } returns mockk {
                    every { meetingStartedById } returns userId
                }

                shouldThrow<TranscriptionSessionNotFoundException> { handler.activate(userId, sessionId) }
            }

            it("완료는 세션 없음 예외를 던진다") {
                val snapshot = mockk<TranscriptionSession> { every { this@mockk.noteId } returns noteId }
                every { repository.findById(sessionId) } returns snapshot
                every { repository.findByIdForUpdate(sessionId) } returns null
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                shouldThrow<TranscriptionSessionNotFoundException> { handler.complete(sessionId) }
            }

            it("완료는 노트가 사라져도 세션 없음 예외를 던진다") {
                val snapshot = mockk<TranscriptionSession> { every { this@mockk.noteId } returns noteId }
                every { repository.findById(sessionId) } returns snapshot
                every { noteRepository.findByIdForUpdate(noteId) } returns null

                shouldThrow<TranscriptionSessionNotFoundException> { handler.complete(sessionId) }
            }

            it("중단은 세션이 사라지면 조용히 반환한다") {
                val snapshot = mockk<TranscriptionSession> { every { this@mockk.noteId } returns noteId }
                every { repository.findById(sessionId) } returns snapshot
                every { repository.findByIdForUpdate(sessionId) } returns null
                every { noteRepository.findByIdForUpdate(noteId) } returns inProgressNote()

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)

                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }

            it("중단은 노트가 사라지면 조용히 반환한다") {
                val snapshot = mockk<TranscriptionSession> { every { this@mockk.noteId } returns noteId }
                every { repository.findById(sessionId) } returns snapshot
                every { noteRepository.findByIdForUpdate(noteId) } returns null

                handler.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)

                verify(exactly = 0) { eventPublisher.publishEvent(any<NoteRecordingStoppedEvent>()) }
            }
        }
    })
