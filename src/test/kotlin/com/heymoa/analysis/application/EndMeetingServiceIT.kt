package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.temporal.ChronoUnit
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class EndMeetingServiceIT : EndMeetingServiceITBase() {
    @Test
    fun `종료 응답은 직후 노트 조회와 같은 값을 돌려준다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        val userId = requireNotNull(fixture.user.id)
        val noteId = requireNotNull(fixture.note.id)

        val ended = service(userId, noteId)
        val reloaded = getNoteService(userId, noteId)

        assertThat(ended).isEqualTo(reloaded)
        assertThat(ended.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(ended.meetingEndedAt).isNotNull()
    }

    @Test
    fun `회의를 종료하면 종료 시각이 상태와 함께 기록된다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        assertThat(findNote(fixture).meetingEndedAt).isNull()

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        val note = findNote(fixture)
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(
            note.meetingEndedAt,
        ).isCloseTo(clock.instant(), org.assertj.core.api.Assertions.within(10, ChronoUnit.SECONDS))
    }

    /**
     * **녹음 중에는 아무도 끝내지 못한다.** 전에는 종료가 ACTIVE 세션을 닫고 `TRUNCATED` 로
     * 봉인했다 — 녹음자 브라우저가 아직 못 보낸 마지막 조각이 남의 종료로 잘렸다. 중지는
     * 세션 주인만 하므로, 종료를 중지 뒤로 미루면 녹음을 멈출 수 있는 사람이 녹음자 하나가 된다.
     */
    @Test
    fun `녹음 중인 회의는 시작자도 종료할 수 없다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)

        assertUntouchedWhileRecording(fixture, session)
    }

    @Test
    fun `녹음 중인 회의는 다른 멤버도 종료할 수 없다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        assertThatThrownBy { service(requireNotNull(other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)

        assertUntouchedWhileRecording(fixture, session)
    }

    @Test
    fun `회의를 종료하면 노트가 ENDED가 되고 종료 이벤트를 발행한다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(applicationEvents.stream(NoteMeetingEndedEvent::class.java).map { it.noteId })
            .containsExactly(fixture.note.id)
    }

    @Test
    fun `이미 종료된 회의는 거부한다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `시작하지 않은 회의는 종료를 거부한다`() {
        val fixture = fixtures.memberWithNote()

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotStartedException::class.java)
    }

    @Test
    fun `세션 완료가 먼저면 완료 상태를 유지하며 회의를 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            null,
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT) }
        sessionJpaRepository.saveAndFlush(session)

        lifecycleHandler.complete(requireNotNull(session.id), session.ownerEpoch)
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    /** 소켓이 붙는 중이다. 붙는 순간 녹음이 시작되므로 녹음 중과 같다. */
    @Test
    fun `연결 중인 READY 세션이 있으면 종료를 거절한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val ready = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), null, clock.instant().plusSeconds(60)),
        )

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)

        assertThat(sessionJpaRepository.findById(requireNotNull(ready.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    /**
     * **시작만 누르고 소켓을 못 붙인 채 떠난 회의다.** 시작이 READY 를 만들며 노트를 IN_PROGRESS 로
     * 올리고, 워치독은 ACTIVE 만 걷는다. 여기서도 거절하면 이 회의는 아무도 끝내지 못한다.
     */
    @Test
    fun `만료된 READY 세션만 남은 회의는 종료하고 그 세션을 닫는다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val expired = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), null, clock.instant().minusSeconds(1)),
        )

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val interrupted = sessionJpaRepository.findById(requireNotNull(expired.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
    }

    @Test
    fun `종료 뒤에 첫 오디오가 저장되고 봉인되면 화자 분리 잡을 한 번 만든다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        assertThat(findNote(fixture).audioRetained).isFalse()
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNull()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)
        assertThat(analysisRequests.request(noteId)).isNull()

        // 다른 인스턴스의 스트림 버퍼가 회의 종료 뒤에 S3와 DB로 flush되는 순서.
        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = "audio/late.pcm",
                bytes = 32_000,
                checksum = "sha256:late",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )
        lifecycleHandler.sealAudio(sessionId, null, 1, 16_000, cause = SealCause.ENDED_WHILE_RECORDING)

        assertThat(findNote(fixture).audioRetained).isTrue()
        val jobId = requireNotNull(diarizationJobRepository.findByNoteId(noteId)?.id)
        lifecycleHandler.sealAudio(sessionId, null, 1, 16_000, cause = SealCause.ENDED_WHILE_RECORDING)
        assertThat(diarizationJobRepository.findByNoteId(noteId)?.id).isEqualTo(jobId)
    }

    /**
     * **시작자 전용이던 자리다.** 먼저 버튼을 누른 사람이 회의록의 주인이 될 이유가 없었고,
     * 실사용에서 「회의를 끝낼 사람이 없다」로 나타났다. 남는 제약은 녹음 중에는 녹음자만 멈출 수
     * 있다는 것이고, 중지된 회의는 누구나 끝낸다.
     */
    @Test
    fun `중지된 회의는 시작자가 아닌 멤버도 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        val other = fixtures.addMember(fixture.workspace, "참여자")

        service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
    }

    @Test
    fun `세션 완료와 회의 종료가 동시에 실행돼도 교착 없이 녹음을 온전히 닫는다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val start = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val complete = executor.submit(
                Callable {
                    start.await()
                    lifecycleHandler.complete(requireNotNull(session.id), session.ownerEpoch)
                },
            )
            val end = executor.submit(
                Callable {
                    start.await()
                    runCatching { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
                },
            )

            complete.get(5, TimeUnit.SECONDS)
            val endResult = end.get(5, TimeUnit.SECONDS)

            // 노트 잠금을 먼저 잡은 쪽이 이긴다. 완료가 먼저면 PAUSED 가 된 회의를 종료하고,
            // 종료가 먼저면 녹음 중이라 물러난다. **어느 쪽이든 세션은 종료가 닫지 않는다.**
            assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
                .isEqualTo(TranscriptionSessionStatus.COMPLETED)
            if (endResult.isSuccess) {
                assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
            } else {
                assertThat(endResult.exceptionOrNull()).isInstanceOf(MeetingRecordingException::class.java)
                assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `두 사람이 동시에 종료해도 한 번만 성공하고 종료 시각은 하나다`() {
        val fixture = fixtures.memberWithNote()
        startAndPause(fixture)
        val other = fixtures.addMember(fixture.workspace, "참여자")
        val noteId = requireNotNull(fixture.note.id)
        val start = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val attempts = listOf(requireNotNull(fixture.user.id), requireNotNull(other.id)).map { userId ->
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { service(userId, noteId) }
                    },
                )
            }.map { it.get(5, TimeUnit.SECONDS) }

            assertThat(attempts.count { it.isSuccess }).isEqualTo(1)
            assertThat(attempts.mapNotNull { it.exceptionOrNull() })
                .hasOnlyElementsOfType(MeetingAlreadyEndedException::class.java)
            assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
            assertThat(findNote(fixture).meetingEndedAt).isEqualTo(
                attempts.single {
                    it.isSuccess
                }.getOrThrow().meetingEndedAt,
            )
        } finally {
            executor.shutdownNow()
        }
    }
}
