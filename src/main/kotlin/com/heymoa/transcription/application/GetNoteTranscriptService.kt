package com.heymoa.transcription.application

import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetNoteTranscriptService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val diarizationView: DiarizationViewHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteTranscript {
        val note = noteAccessHandler.requireNoteMember(userId, noteId)
        val sessions = sessionRepository.findAllByNoteIdOrderByStartedAt(noteId)
        val objectsBySession = audioObjectRepository.findAllByNoteIdOrderByCapture(noteId)
            .groupBy { it.transcriptionSessionId }

        val views = sessions.mapNotNull { session ->
            val startedAt = session.anchorAt ?: session.startedAt ?: return@mapNotNull null
            AudioGaps.SessionView(
                sessionId = requireNotNull(session.id),
                noteOffsetMs = session.noteOffsetMs ?: 0,
                sampleRate = session.sampleRate ?: CaptureContract.SAMPLE_RATE,
                anchorAt = startedAt,
                endedAt = session.endedAt,
                objects = objectsBySession[session.id].orEmpty().map {
                    AudioGaps.ObjectView(
                        captureStartSamples = it.captureStartSamples,
                        captureEndSamples = it.captureEndSamples,
                        firstChunkSeq = it.firstChunkSeq,
                        lastChunkSeq = it.lastChunkSeq,
                    )
                },
            )
        }

        return NoteTranscript(
            recording = NoteTranscript.Recording(
                // 세션이 하나도 없으면 회의 축이 아직 없다. 노트가 만들어진 시각으로 답한다 —
                // 화면이 원점 없이는 아무것도 못 그리고, 그 노트에는 그릴 것도 없다.
                startedAt = views.firstOrNull()?.anchorAt ?: note.createdAt,
                seal = note.recordingSeal,
                durationMs = durationMs(sessions),
                audioRetained = note.audioRetained,
            ),
            diarization = diarizationView.of(noteId),
            segments = transcriptQueryDao.findAllByNoteId(noteId),
            gaps = AudioGaps.derive(views),
        )
    }

    /**
     * 마지막 세션의 원점 + 그 세션의 길이.
     *
     * **`captureSpanSamples` 를 쓴다** — 소리가 있는 샘플만 더하면 잃은 만큼 뒤가 당겨진다.
     * 아직 적재가 없는 세션(옛 노트가 전부 그렇다)은 벽시계로 떨어진다.
     */
    private fun durationMs(sessions: List<TranscriptionSession>): Long {
        val last = sessions.lastOrNull() ?: return 0
        val offset = last.noteOffsetMs ?: 0
        val span = last.captureSpanSamples
        if (span != null) {
            val sampleRate = last.sampleRate ?: CaptureContract.SAMPLE_RATE
            return offset + span * 1_000L / sampleRate
        }
        val startedAt = last.startedAt ?: return offset
        val endedAt = last.endedAt ?: return offset
        return offset + (endedAt.toEpochMilli() - startedAt.toEpochMilli()).coerceAtLeast(0)
    }
}
