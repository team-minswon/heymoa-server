package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class EndMeetingServiceSealIT : EndMeetingServiceITBase() {
    @Test
    fun `녹음자 기기의 리스가 식었으면 다른 멤버가 종료한다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also {
                it.activate(clock.instant().minusSeconds(40), 0, CaptureContract.SAMPLE_RATE, 1)
                it.attach("tab-a", clock.instant().minusSeconds(20))
            },
        )
        val other = fixtures.addMember(fixture.workspace, "참여자")

        val lines = LogCapture(OpenTranscriptionSessionCleanupHandler::class).use { logs ->
            service(requireNotNull(other.id), requireNotNull(fixture.note.id))
            logs.lines("회의 종료 판정")
        }

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val closed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
        assertThat(lines.single()).contains(
            "noteId=${fixture.note.id}",
            "recording=false",
            "sessionStatus=ACTIVE",
            "leaseHeld=false",
            "leaseAgeMs=20",
        )
    }

    @Test
    fun `리스가 식은 세션의 소리가 S3 에만 있어도 종료가 그 소리로 봉인하고 화자 분리 잡을 만든다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, requireNotNull(fixture.user.id), clock.instant().plusSeconds(60))
                .also {
                    it.activate(clock.instant().minusSeconds(40), 0, CaptureContract.SAMPLE_RATE, 1)
                    it.attach("tab-a", clock.instant().minusSeconds(20))
                },
        )
        val sessionId = requireNotNull(session.id)
        val store = InMemoryAudioObjectStore()
        val samples = 16_000
        assertThat(
            audioIngest(store).put(
                noteId,
                sessionId,
                1,
                SessionAudioBuffer.PendingObject(0, 0, 9, ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE)),
            ),
        ).isTrue()

        endMeetingService(audioIngest(store))(requireNotNull(fixture.user.id), noteId)

        val sealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(sealed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(sealed.audioSamples).isEqualTo(samples.toLong())
        assertThat(findNote(fixture).audioRetained).isTrue()
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.noteId })
            .containsExactly(noteId)
        assertThat(diarizationJobRepository.findByNoteId(noteId)).isNotNull()
    }

    @Test
    fun `새 시작이 버려진 남의 세션을 걷을 때 S3 에만 있는 소리로 봉인한다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, requireNotNull(fixture.user.id), clock.instant().plusSeconds(60))
                .also {
                    it.activate(clock.instant().minusSeconds(600), 0, CaptureContract.SAMPLE_RATE, 1)
                    it.attach("tab-a", clock.instant().minusSeconds(600))
                },
        )
        val sessionId = requireNotNull(session.id)
        val store = InMemoryAudioObjectStore()
        val samples = 16_000
        assertThat(
            audioIngest(store).put(
                noteId,
                sessionId,
                1,
                SessionAudioBuffer.PendingObject(0, 0, 9, ByteArray(samples * CaptureContract.BYTES_PER_SAMPLE)),
            ),
        ).isTrue()
        val other = fixtures.addMember(fixture.workspace, "다른 참여자")

        startService(audioIngest(store))(StartTranscriptionSessionCommand(requireNotNull(other.id), noteId))

        val sealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(sealed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(sealed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        assertThat(sealed.audioSamples).isEqualTo(samples.toLong())
        assertThat(findNote(fixture).audioRetained).isTrue()
    }

    @Test
    fun `회의 종료로 봉인된 뒤 detach 가 올린 꼬리를 봉인에 더하고 종료 뒤 봉인을 다시 알린다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = requireNotNull(startCooledRecording(fixture).id)
        val ingest = audioIngest(InMemoryAudioObjectStore())
        ingest.put(noteId, sessionId, 1, pcm(captureStart = 0, first = 0, last = 382, samples = 16_000))
        ingest.retryPendingRows()
        val other = fixtures.addMember(fixture.workspace, "참여자")
        endMeetingService(ingest)(requireNotNull(other.id), noteId)
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isEqualTo(16_000)

        val lines = LogCapture(TranscriptionSessionLifecycleHandler::class).use { logs ->
            ingest.put(noteId, sessionId, 1, pcm(captureStart = 16_000, first = 383, last = 551, samples = 8_000))
            ingest.retryPendingRows()
            logs.lines("닫힌 세션의 늦은 오디오 봉인 추가 완료")
        }

        val resealed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(resealed.audioSamples).isEqualTo(24_000)
        assertThat(resealed.captureSpanSamples).isEqualTo(24_000)
        assertThat(findNote(fixture).recordingSeal).isEqualTo(RecordingSeal.TRUNCATED)
        assertThat(lines.single()).contains(
            "sessionId=$sessionId",
            "noteId=$noteId",
            "fromSeq=383",
            "toSeq=551",
            "audioSamples=24000",
        )
        assertThat(sealedAfterEndEvents(noteId)).isEqualTo(1)
    }

    @Test
    fun `회의 종료로 봉인된 뒤 S3 대조가 되살린 꼬리도 봉인에 더한다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = requireNotNull(startCooledRecording(fixture).id)
        val store = InMemoryAudioObjectStore()
        val ingest = audioIngest(store)
        ingest.put(noteId, sessionId, 1, pcm(captureStart = 0, first = 0, last = 382, samples = 16_000))
        ingest.retryPendingRows()
        val other = fixtures.addMember(fixture.workspace, "참여자")
        endMeetingService(ingest)(requireNotNull(other.id), noteId)
        audioIngest(
            store,
        ).put(noteId, sessionId, 1, pcm(captureStart = 16_000, first = 383, last = 551, samples = 8_000))

        ingest.reconcileSession(sessionId)

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isEqualTo(24_000)
        assertThat(sealedAfterEndEvents(noteId)).isEqualTo(1)
    }

    @Test
    fun `스트림 봉인을 기다리는 세션에 들어온 행은 봉인을 앞당기지 않고 정산이 센다`() {
        val fixture = fixtures.memberWithNote()
        val noteId = requireNotNull(fixture.note.id)
        val sessionId = endedWhileRecordingBeforeApp694(fixture)
        val ingest = audioIngest(InMemoryAudioObjectStore())
        ingest.put(noteId, sessionId, 1, pcm(captureStart = 0, first = 0, last = 9, samples = 16_000))
        ingest.retryPendingRows()
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isNull()
        assertThat(analysisFlow(noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)

        settleTimedOutAudio.settle(noteId, sessionId, clock.instant().plusSeconds(1))

        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().audioSamples).isEqualTo(16_000)
        assertThat(findNote(fixture).audioRetained).isTrue()
        assertThat(sealedAfterEndEvents(noteId)).isEqualTo(1)
    }

    @Test
    fun `녹음자 기기가 리스를 쥐고 있으면 판정 줄에 녹음 중으로 남긴다`() {
        val fixture = fixtures.memberWithNote()
        startRecording(fixture)

        val lines = LogCapture(OpenTranscriptionSessionCleanupHandler::class).use { logs ->
            assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
                .isInstanceOf(MeetingRecordingException::class.java)
            logs.lines("회의 종료 판정")
        }

        assertThat(lines.single()).contains("recording=true", "sessionStatus=ACTIVE", "leaseHeld=true")
    }

    @Test
    fun `옛 서버가 조각 시각만 밀고 있는 녹음은 다른 멤버도 종료할 수 없다`() {
        val fixture = fixtures.memberWithNote()
        startMeeting(fixture)
        val session = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                requireNotNull(fixture.user.id),
                clock.instant().plusSeconds(60),
            ).also { it.activate(clock.instant().minusSeconds(600), 0, CaptureContract.SAMPLE_RATE, 1) },
        )
        jdbcTemplate.update(
            "update transcription_sessions set last_chunk_at = ? where id = ?",
            java.sql.Timestamp.from(clock.instant().minusSeconds(10)),
            session.id,
        )
        val other = fixtures.addMember(fixture.workspace, "참여자")

        assertThatThrownBy { service(requireNotNull(other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingRecordingException::class.java)
        assertUntouchedWhileRecording(fixture, session)
    }

    @Test
    fun `녹음자가 중지한 뒤 다른 멤버가 종료하면 온전히 봉인된 채 끝난다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val sessionId = requireNotNull(session.id)
        val other = fixtures.addMember(fixture.workspace, "참여자")
        lifecycleHandler.sealAudio(sessionId, 0, 0, 16_000, cause = SealCause.STOPPED)
        lifecycleHandler.complete(sessionId, session.ownerEpoch)

        val ended = service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(ended.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(findNote(fixture).recordingSeal).isEqualTo(RecordingSeal.COMPLETE)
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    @Test
    fun `녹음자가 떠나 워치독이 세션을 닫은 뒤에는 다른 멤버가 종료한다`() {
        val fixture = fixtures.memberWithNote()
        val session = startRecording(fixture)
        val sessionId = requireNotNull(session.id)
        val other = fixtures.addMember(fixture.workspace, "참여자")
        lifecycleHandler.interrupt(sessionId, TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.PAUSED)

        service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val closed = sessionJpaRepository.findById(sessionId).orElseThrow()
        assertThat(closed.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(closed.endReason).isEqualTo(TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT)
    }
}
