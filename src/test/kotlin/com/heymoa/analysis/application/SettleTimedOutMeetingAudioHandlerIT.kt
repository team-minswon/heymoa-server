package com.heymoa.analysis.application

import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.support.metrics.MeterCapture
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SettleTimedOutMeetingAudioHandlerIT : EndMeetingServiceITBase() {
    @Test
    fun `정산 시간 초과로 봉인하면 TRUNCATED 한 번과 전사만 남은 소리를 잃은 소리로 센다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(sessionId, noteId, 1, "마지막", 0, 3_000))

        MeterCapture().use { meters ->
            settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))
            settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))

            assertThat(meters.counter("transcription.session.sealed", "seal", "TRUNCATED")).isEqualTo(1.0)
            assertThat(meters.counter("transcription.audio.lost")).isEqualTo(3_000.0)
        }
    }

    @Test
    fun `종료된 스트림이 돌아오지 않으면 정산 시간 초과로 분석 대기를 푼다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)

        settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isZero()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNull()

        audioObjectJpaRepository.saveAndFlush(
            AudioObject.create(
                transcriptionSessionId = sessionId,
                objectSeq = 0,
                s3Key = "audio/after-timeout.pcm",
                bytes = 32_000,
                checksum = "sha256:after-timeout",
                firstChunkSeq = 0,
                lastChunkSeq = 1,
                captureStartSamples = 0,
            ),
        )
        lifecycleHandler.sealAudio(sessionId, null, 1, 16_000, cause = SealCause.ENDED_WHILE_RECORDING)
        assertThat(findNote(fixture).audioRetained).isTrue()
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNotNull()
    }

    @Test
    fun `예약 정산은 오래된 미봉인 종료 세션만 한 번 처리한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val noteId = requireNotNull(fixture.note.id)
        val oldTime = clock.instant().minusSeconds(180)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                noteId,
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also {
                it.activate(oldTime, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                it.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, oldTime.plusSeconds(1))
            },
        )
        fixture.note.endMeeting(oldTime.plusSeconds(1))
        noteStore.saveAndFlush(fixture.note)
        val sessionId = requireNotNull(session.id)

        settleTimedOutAudioScheduler.run()

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isZero()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNull()
        val sealedEvents = applicationEvents.stream(
            com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent::class.java,
        )
            .filter { it.noteId == noteId }
            .count()
        assertThat(sealedEvents).isEqualTo(1)

        settleTimedOutAudioScheduler.run()
        assertThat(
            applicationEvents.stream(com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent::class.java)
                .filter { it.noteId == noteId }
                .count(),
        ).isEqualTo(1)
    }

    @Test
    fun `정상 중지 뒤 봉인이 빠진 세션도 분석을 막고 예약 정산으로 복구한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val noteId = requireNotNull(fixture.note.id)
        val oldTime = clock.instant().minusSeconds(180)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, requireNotNull(fixture.user.id), clock.instant().plusSeconds(60)).also {
                it.activate(oldTime, 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
                it.complete(oldTime.plusSeconds(1))
            },
        )
        fixture.note.endMeeting(oldTime.plusSeconds(1))
        noteStore.saveAndFlush(fixture.note)
        val sessionId = requireNotNull(session.id)

        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)
        settleTimedOutAudioScheduler.run()

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isZero()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }
}
