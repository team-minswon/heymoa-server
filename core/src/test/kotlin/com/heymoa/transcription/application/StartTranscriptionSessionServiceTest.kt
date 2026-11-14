package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.NamedConstraintViolation
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private const val USER_ID = "0HZX2K7M9Q4AA"
private const val NOTE_ID = "0HZX2K7M9Q4AB"

/**
 * 같은 노트에 시작 요청 둘이 동시에 오면 `findOpenByNoteIdForUpdate` 가 둘 다 빈손일 수 있고,
 * 그러면 둘 다 INSERT 해서 둘째가 `uk_transcription_sessions_note_open` 에 걸린다. 운영에서
 * 실제로 났고(2026-09-18) 500 + ERROR 로 새었다. 화면이 아는 409 로 받는다.
 *
 * 통합 검사로는 못 만든다 — 노트 행 잠금이 둘을 직렬화해서 둘째는 열린 세션을 보고 정상 409 로
 * 간다. 제약이 걸리는 경로는 저장이 던지게 해서 본다.
 */
class StartTranscriptionSessionServiceTest :
    DescribeSpec({
        fun constraintViolation(constraint: String) = DataIntegrityViolationException(
            "could not execute statement",
            NamedConstraintViolation("duplicate key", constraint),
        )

        fun service(
            repository: TranscriptionSessionRepository,
            startedById: String? = null,
            alert: NewWorkspaceMeetingStartAlert = mockk(relaxed = true),
        ): StartTranscriptionSessionService {
            val note = mockk<Note>(relaxed = true) {
                every { meetingStatus } returns MeetingStatus.NOT_STARTED
                every { meetingStartedById } returns startedById
                every { projectId } returns "P1"
            }
            val accessHandler = mockk<NoteAccessHandler> {
                every { requireNoteMember(USER_ID, NOTE_ID) } returns note
                every { requireNoteWithProject(USER_ID, NOTE_ID) } returns mockk(relaxed = true)
                every { requireNoteMemberForUpdate(USER_ID, NOTE_ID) } returns note
            }
            val properties = mockk<TranscriptionProperties> {
                every { readyTimeout } returns Duration.ofSeconds(30)
                every { watchdog.abandonAfter } returns Duration.ofSeconds(60)
            }
            val publisher = mockk<ApplicationEventPublisher> { every { publishEvent(any<Any>()) } just runs }
            return StartTranscriptionSessionService(
                accessHandler,
                mockk(relaxed = true),
                repository,
                Clock.fixed(Instant.parse("2026-09-18T08:12:00Z"), ZoneOffset.UTC),
                properties,
                publisher,
                mockk(relaxed = true),
                mockk(relaxed = true),
                TransactionTemplate(mockk(relaxed = true)),
                alert,
                mockk(relaxed = true),
                mockk(relaxed = true),
                mockk(relaxed = true),
                // 집행 대상이 아닌 공간: 사용량을 준비하지 않는다
                mockk<RecordingUsagePort> { every { prepare(any(), any()) } returns null },
            )
        }

        describe("열린 세션 유일 제약에 걸리면") {
            // **운영에서 던지는 자리는 `flush()` 다.** 식별자가 `@Tsid`(실행 전 생성기)라
            // `persist()` 는 INSERT 를 미루고, 제약은 flush 때 터진다. `save` 만 던지게 해 두면
            // `flush()` 를 try 밖으로 옮겨도 검사가 초록이라 운영만 500 으로 돌아간다.
            it("★ flush 에서 터져도 409 예외로 바꾼다 — 실제로 여기서 터진다") {
                val repository = mockk<TranscriptionSessionRepository> {
                    every { findOpenByNoteIdForUpdate(NOTE_ID) } returns null
                    every { save(any()) } answers { firstArg() }
                    every { flush() } throws constraintViolation("uk_transcription_sessions_note_open")
                }

                shouldThrow<ActiveTranscriptionSessionException> {
                    service(repository)(StartTranscriptionSessionCommand(USER_ID, NOTE_ID))
                }
            }

            it("save 가 곧바로 던져도 409 예외로 바꾼다") {
                val repository = mockk<TranscriptionSessionRepository> {
                    every { findOpenByNoteIdForUpdate(NOTE_ID) } returns null
                    every { save(any()) } throws constraintViolation("uk_transcription_sessions_note_open")
                }

                shouldThrow<ActiveTranscriptionSessionException> {
                    service(repository)(StartTranscriptionSessionCommand(USER_ID, NOTE_ID))
                }
            }
        }

        describe("다른 제약에 걸리면") {
            it("그대로 올린다 — 모르는 것을 409 로 접으면 데이터 버그가 숨는다") {
                val repository = mockk<TranscriptionSessionRepository> {
                    every { findOpenByNoteIdForUpdate(NOTE_ID) } returns null
                    every { save(any()) } answers { firstArg() }
                    every { flush() } throws constraintViolation("fk_transcription_sessions_note")
                }

                shouldThrow<DataIntegrityViolationException> {
                    service(repository)(StartTranscriptionSessionCommand(USER_ID, NOTE_ID))
                }
            }
        }
        describe("신규 워크스페이스 회의 시작 알림") {
            fun repository() = mockk<TranscriptionSessionRepository> {
                every { findOpenByNoteIdForUpdate(NOTE_ID) } returns null
                every { save(any()) } answers {
                    mockk<TranscriptionSession>(relaxed = true) {
                        every { id } returns "S1"
                        every { noteId } returns NOTE_ID
                        every { status } returns TranscriptionSessionStatus.READY
                        every { readyExpiresAt } returns Instant.EPOCH
                    }
                }
                every { flush() } just runs
            }

            it("회의를 처음 시작할 때만 부른다") {
                val alert = mockk<NewWorkspaceMeetingStartAlert>(relaxed = true)
                val result = service(
                    repository(),
                    startedById = null,
                    alert = alert,
                )(StartTranscriptionSessionCommand(USER_ID, NOTE_ID))

                result.created shouldBe true
                result.session.sessionId shouldBe "S1"
                result.session.noteId shouldBe NOTE_ID
                verify(exactly = 1) { alert(USER_ID, NOTE_ID, "P1") }
            }

            it("재개는 안 부른다") {
                val alert = mockk<NewWorkspaceMeetingStartAlert>(relaxed = true)
                val result = service(
                    repository(),
                    startedById = USER_ID,
                    alert = alert,
                )(StartTranscriptionSessionCommand(USER_ID, NOTE_ID))

                result.created shouldBe true
                result.session.sessionId shouldBe "S1"
                result.session.noteId shouldBe NOTE_ID
                verify(exactly = 0) { alert(any(), any(), any()) }
            }
        }
    })
