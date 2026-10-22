package com.heymoa.eventstream.application

import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.diarization.application.event.DiarizationFailedEvent
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.UserEventHintPort
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.event.MeetingReviewConfirmedEvent
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.NoteChangeAspect
import com.heymoa.shared.domain.NoteChangeAspect.ANALYSIS
import com.heymoa.shared.domain.NoteChangeAspect.MEETING
import com.heymoa.shared.domain.ProjectView
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamMetrics
import com.heymoa.shared.infra.UserEventStreamProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

/**
 * 분석 흐름·회의 상태에 영향을 주는 사실의 **원천 목록**이다 (APP-1331). 분석 흐름은 원본 사실에서 계산하므로 하나라도 힌트를
 * 안 내면 web 이 그 화면의 폴링을 줄인 순간 화면이 조용히 멈춘다. 사실을 빼거나 면을 바꾸면 이 표가 깨진다.
 * 발행 지점 자체(요청 보관·콜백 저장·거절·만료가 [MeetingAnalysisChangedEvent] 를 내는 곳 등)는
 * `EventListenerTimingBaselineTest` 의 `publish` 줄이 지킨다.
 */
class NoteChangedHintListenerTest :
    DescribeSpec({
        val noteId = "0HZX2K7M9Q4AF"
        val projectId = "0HZX2K7M9Q4AG"
        val workspaceId = "0HZX2K7M9Q4AH"
        val flow = MeetingAnalysisFlow(MeetingAnalysisFlowStatus.ANALYZING, emptyList())

        /** 사실 → 그 사실을 실어 오는 이벤트 → 기대하는 면. */
        val sources: List<Triple<String, Any, Set<NoteChangeAspect>>> = listOf(
            Triple("분석 요청 보관", MeetingAnalysisChangedEvent(noteId, Instant.EPOCH, flow), setOf(ANALYSIS)),
            Triple("분석 콜백 저장", MeetingAnalysisChangedEvent(noteId, Instant.EPOCH, flow), setOf(ANALYSIS)),
            Triple("분석 거절", MeetingAnalysisChangedEvent(noteId, Instant.EPOCH, flow), setOf(ANALYSIS)),
            Triple("분석 만료", MeetingAnalysisChangedEvent(noteId, Instant.EPOCH, flow), setOf(ANALYSIS)),
            Triple("오디오 봉인", NoteAudioSealedAfterMeetingEndEvent(noteId), setOf(ANALYSIS)),
            Triple("화자 분리 완료", DiarizationCompletedEvent(noteId), setOf(ANALYSIS)),
            Triple("화자 분리 실패", DiarizationFailedEvent(noteId), setOf(ANALYSIS)),
            Triple("검토 확정", MeetingReviewConfirmedEvent(noteId), setOf(ANALYSIS)),
            Triple("회의 종료", NoteMeetingEndedEvent(noteId), setOf(MEETING, ANALYSIS)),
            Triple("회의 시작", NoteMeetingStartedEvent(noteId), setOf(MEETING)),
            Triple("녹음 시작", NoteRecordingStartedEvent(noteId, "session"), setOf(MEETING)),
            Triple("녹음 중지", NoteRecordingStoppedEvent(noteId, "session"), setOf(MEETING)),
        )

        fun deliver(listener: NoteChangedHintListener, event: Any) = when (event) {
            is MeetingAnalysisChangedEvent -> listener.onAnalysisChanged(event)
            is NoteAudioSealedAfterMeetingEndEvent -> listener.onAudioSealed(event)
            is DiarizationCompletedEvent -> listener.onDiarizationCompleted(event)
            is DiarizationFailedEvent -> listener.onDiarizationFailed(event)
            is MeetingReviewConfirmedEvent -> listener.onReviewConfirmed(event)
            is NoteMeetingEndedEvent -> listener.onMeetingState(event)
            is NoteMeetingStartedEvent -> listener.onMeetingState(event)
            is NoteRecordingStartedEvent -> listener.onMeetingState(event)
            is NoteRecordingStoppedEvent -> listener.onMeetingState(event)
            else -> error("원천 목록에 없는 이벤트입니다: ${event.javaClass.simpleName}")
        }

        fun fixture(
            enabled: Boolean = true,
            note: Note? = mockk { every { this@mockk.projectId } returns projectId },
        ): Pair<NoteChangedHintListener, MutableList<UserEventHint>> {
            val published = mutableListOf<UserEventHint>()
            val notes = mockk<NoteRepository> { every { findById(noteId) } returns note }
            val projects = mockk<ProjectReader> {
                every { findById(projectId) } returns ProjectView(projectId, workspaceId, "출시", 0L)
            }
            val port = mockk<UserEventHintPort> {
                every { publish(any()) } answers
                    { published += firstArg<UserEventHint>() }
            }
            val listener = NoteChangedHintListener(
                notes,
                projects,
                port,
                UserEventStreamProperties(enabled = enabled),
                UserEventStreamMetrics(),
            )
            return listener to published
        }

        describe("원천 목록의 사실마다") {
            sources.forEach { (fact, event, aspects) ->
                it("$fact 은 같은 워크스페이스로 note.changed 를 낸다") {
                    val (listener, published) = fixture()

                    deliver(listener, event)

                    // 회의 상태가 바뀌면 목록 행도 바뀌어 notes.changed 를 같이 낸다(APP-1343)
                    val list = listOf(UserEventHint.NotesChanged(workspaceId, projectId)).takeIf { MEETING in aspects }
                    published shouldContainExactly
                        listOf(UserEventHint.NoteChanged(workspaceId, noteId, aspects)) + list.orEmpty()
                }
            }

            it("분석 흐름에 영향을 주는 사실은 아홉 가지다") {
                sources.count { ANALYSIS in it.third } shouldBe 12 - 3
            }
        }

        describe("내지 않는 경우") {
            it("꺼져 있으면 조회도 발행도 하지 않는다") {
                val notes = mockk<NoteRepository>()
                val port = mockk<UserEventHintPort>()
                val listener = NoteChangedHintListener(
                    notes,
                    mockk(),
                    port,
                    UserEventStreamProperties(enabled = false),
                    UserEventStreamMetrics(),
                )

                listener.onReviewConfirmed(MeetingReviewConfirmedEvent(noteId))

                verify(exactly = 0) { notes.findById(any()) }
                verify(exactly = 0) { port.publish(any()) }
            }

            it("노트가 이미 지워졌으면 버린다") {
                val (listener, published) = fixture(note = null)

                listener.onDiarizationFailed(DiarizationFailedEvent(noteId))

                published.shouldBeEmpty()
            }
        }
    })
