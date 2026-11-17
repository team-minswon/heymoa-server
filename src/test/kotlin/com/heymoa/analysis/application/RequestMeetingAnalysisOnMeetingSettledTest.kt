package com.heymoa.analysis.application

import ch.qos.logback.classic.Level
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunCompletedEvent
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.log.LogCapture
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import java.net.URI

private const val NOTE_ID = "0HZX2K7M9Q4AB"

/** 플래그를 `@TestPropertySource` 로 켜지 않습니다. 컨텍스트 캐시 키를 갈라 스프링을 한 벌 더 띄웁니다. */
class RequestMeetingAnalysisOnMeetingSettledTest :
    DescribeSpec({
        val handler = mockk<RequestMeetingAnalysisHandler>()
        val notes = mockk<NoteRepository>()
        val inline = TaskExecutor { it.run() }

        fun listener(autoRequest: Boolean = true, executor: TaskExecutor = inline) =
            RequestMeetingAnalysisOnMeetingSettled(
                handler,
                notes,
                AnalysisProperties(
                    ai = AnalysisProperties.AiProperties(URI.create("http://ai"), URI.create("http://server")),
                    autoRequest = autoRequest,
                ),
                executor,
            )

        beforeTest { clearMocks(handler, notes) }

        describe("회의가 가라앉으면") {
            it("종료와 화자 분리 완료는 각각 한 번씩 요청으로 이어진다") {
                every { handler.request(NOTE_ID) } returns null

                listener().onMeetingEnded(NoteMeetingEndedEvent(NOTE_ID))
                listener().onDiarizationCompleted(DiarizationCompletedEvent(NOTE_ID))

                verify(exactly = 2) { handler.request(NOTE_ID) }
            }

            it("반영 완료는 회의가 끝난 노트만 넘긴다") {
                every { handler.request(NOTE_ID) } returns null
                every { notes.findById(NOTE_ID) } returns note(MeetingStatus.IN_PROGRESS)

                listener().onRunCompleted(TranscriptAnalysisRunCompletedEvent(NOTE_ID, "0HZRUN00001AB"))

                verify(exactly = 0) { handler.request(any()) }

                every { notes.findById(NOTE_ID) } returns note(MeetingStatus.ENDED)
                listener().onRunCompleted(TranscriptAnalysisRunCompletedEvent(NOTE_ID, "0HZRUN00001AB"))

                verify(exactly = 1) { handler.request(NOTE_ID) }
            }

            it("노트가 사라졌으면 넘기지 않는다") {
                every { notes.findById(NOTE_ID) } returns null

                listener().onRunCompleted(TranscriptAnalysisRunCompletedEvent(NOTE_ID, "0HZRUN00001AB"))

                verify(exactly = 0) { handler.request(any()) }
            }

            it("자동 요청이 꺼져 있으면 executor 까지 가지 않는다") {
                val executor = mockk<TaskExecutor>()

                listener(autoRequest = false, executor = executor).onMeetingEnded(NoteMeetingEndedEvent(NOTE_ID))

                verify(exactly = 0) { executor.execute(any()) }
                verify(exactly = 0) { handler.request(any()) }
            }
        }

        // 여기서 던지면 `AFTER_COMMIT` 리스너를 부른 스레드로 올라가는데, 그 트랜잭션은 이미 커밋돼 성공한 종료가 실패로 보입니다.
        describe("넘기지 못해도") {
            it("executor 가 거부하면 삼키고 남긴다") {
                val executor = mockk<TaskExecutor>()
                every { executor.execute(any()) } throws TaskRejectedException("가득 찼다")

                LogCapture(RequestMeetingAnalysisOnMeetingSettled::class).use { logs ->
                    listener(executor = executor).onMeetingEnded(NoteMeetingEndedEvent(NOTE_ID))

                    val line = logs.lines("회의 분석 요청 전달 거절", Level.WARN).single()
                    line shouldContain "noteId=$NOTE_ID"
                    line shouldContain "exception=TaskRejectedException"
                }

                verify(exactly = 1) { executor.execute(any()) }
            }

            it("도메인 거절은 WARN 한 줄이고 스택과 예외 메시지를 싣지 않는다") {
                every { handler.request(NOTE_ID) } throws MeetingReviewNotFoundException()

                LogCapture(RequestMeetingAnalysisOnMeetingSettled::class).use { logs ->
                    listener().onMeetingEnded(NoteMeetingEndedEvent(NOTE_ID))

                    val line = logs.lines("회의 분석 자동 요청 거절", Level.WARN).single()
                    line shouldContain "exception=MeetingReviewNotFoundException"
                    line shouldNotContain "찾을 수 없습니다"
                }
            }

            it("요청이 터져도 이벤트 스레드로 안 올라온다") {
                every { handler.request(NOTE_ID) } throws IllegalStateException("ai 가 안 받는다")

                LogCapture(RequestMeetingAnalysisOnMeetingSettled::class).use { logs ->
                    listener().onMeetingEnded(NoteMeetingEndedEvent(NOTE_ID))

                    logs.lines("회의 분석 자동 요청 실패", Level.ERROR) shouldHaveSize 1
                }

                verify(exactly = 1) { handler.request(NOTE_ID) }
            }
        }
    })

private fun note(status: MeetingStatus): Note = mockk<Note> {
    every { meetingStatus } returns status
}
