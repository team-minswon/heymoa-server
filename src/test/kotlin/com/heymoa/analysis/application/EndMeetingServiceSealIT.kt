package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.support.log.LogCapture
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
import com.heymoa.transcription.application.dto.SealCause
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.SessionAudioBuffer
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class EndMeetingServiceSealIT : EndMeetingServiceITBase() {
    /**
     * D-10. 끊긴 ACTIVE 세션은 워치독까지 남는다. 「열린 세션이면 녹음 중」이면 끊긴 녹음 하나가 회의 종료를
     * 몇 분씩 막는다. 녹음자 기기가 리스를 놓았으면(15초) 누구나 끝낸다.
     */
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

    /**
     * 녹음하던 서버가 S3 에 올리고 ACK 한 뒤, 행을 남기기 전에 죽었다. 워치독(60초)보다 회의 종료가 먼저 오면
     * 종료가 봉인한다 — 행만 세면 소리 0 으로 굳고 `audioRetained=false` 라 화자 분리 잡이 영영 안 생긴다.
     */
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

    /** 같은 구멍이 새 시작에도 있다. 워치독보다 누가 먼저 다시 시작하면 그 시작이 버려진 세션을 봉인한다. */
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

    /**
     * docker Q8. 녹음자 망이 조용히 끊긴 사이 다른 멤버가 회의를 끝내 세션이 봉인됐다. 망이 풀리며 옛 소켓 닫힘이 쉬던 조각의
     * 주인 확인을 이겨 detach 가 남은 소리를 올렸다 — 봉인을 안 부르는 길이다. 닫힌 뒤 들어온 행이 봉인과 종료 뒤 계기에서
     * 빠지면 화자 분리·합본이 꼬리를 못 본다.
     */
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
            logs.lines("닫힌 세션에 늦게 들어온 소리를 봉인에 더합니다")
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

    /** 같은 꼬리가 죽은 서버의 줄에 있었다. 행은 다음 대조가 S3 에서 되살리고, 그 길도 봉인에 더한다. */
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

    /**
     * 봉인 전(스트림 봉인 대기)에 들어온 행은 봉인을 앞당기지 않는다 — 앞당기면 분석이 스트림의 마지막 소리를 안 기다린다.
     * 스트림이 끝내 안 오면 정산이 그 행으로 센다.
     */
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

    /**
     * 롤링 배포에서 옛 서버는 `lease_until` 을 모르고 `last_chunk_at` 만 민다. 리스만 보면 옛 서버에서 녹음 중인 회의를
     * 새 서버가 끝낸다 (codex 적대적 리뷰 2차 P1)
     */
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
        // 스트림이 `stop` 을 받으면 봉인하고 완료한다.
        lifecycleHandler.sealAudio(sessionId, 0, 0, 16_000, cause = SealCause.STOPPED)
        lifecycleHandler.complete(sessionId, session.ownerEpoch)

        val ended = service(requireNotNull(other.id), requireNotNull(fixture.note.id))

        assertThat(ended.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(findNote(fixture).recordingSeal).isEqualTo(RecordingSeal.COMPLETE)
        assertThat(sessionJpaRepository.findById(sessionId).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
    }

    /** 녹음자 브라우저가 죽어도 회의가 갇히지 않는다 — 워치독이 버려진 세션을 닫아 노트를 PAUSED 로 돌린다. */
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
