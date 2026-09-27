package com.heymoa.transcription.application

import com.heymoa.diarization.application.DiarizationViewHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptGaps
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
    private val transcriptGapRepository: TranscriptGapRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteTranscript {
        val note = noteAccessHandler.requireNoteMember(userId, noteId)
        val sessions = sessionRepository.findAllByNoteIdOrderByStartedAt(noteId)
        val objectsBySession = AudioObject.retain(audioObjectRepository.findAllByNoteIdOrderByCapture(noteId))
            .groupBy { it.source.transcriptionSessionId }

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
                        // 잘린 쪽 끝은 다른 구간과 맞닿아 공백이 아니다. 번호는 공백 가장자리에서만 읽힌다
                        firstChunkSeq = it.source.firstChunkSeq,
                        lastChunkSeq = it.source.lastChunkSeq,
                    )
                },
                recordedOriginSamples = session.captureOriginSamples,
                lostUntilMs = MeetingAxis.abandonedUntil(session.endReason, session.endedAt, session.leaseUntil)
                    ?.let { (session.noteOffsetMs ?: 0) + axisLengthMs(session) },
            )
        }

        val segments = transcriptQueryDao.findAllByNoteId(noteId)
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
            segments = segments,
            gaps = AudioGaps.derive(views),
            transcriptGaps = TranscriptGaps.visible(
                transcriptGapRepository.findAllByNoteId(noteId),
                segments.map { it.startedAtMs to it.endedAtMs },
            ),
        )
    }

    /**
     * 마지막 세션의 원점 + 그 세션의 길이. 길이 규칙은 원점을 만든 규칙과 같다
     * ([com.heymoa.transcription.domain.MeetingAxis.sessionLengthMs]).
     */
    private fun durationMs(sessions: List<TranscriptionSession>): Long {
        val last = sessions.lastOrNull() ?: return 0
        return (last.noteOffsetMs ?: 0) + axisLengthMs(last)
    }

    private fun axisLengthMs(session: TranscriptionSession): Long {
        val startedAt = session.startedAt ?: return 0
        val endedAt = session.endedAt ?: return 0
        return MeetingAxis.sessionLengthMs(
            startedAt,
            endedAt,
            session.captureSpanSamples,
            session.sampleRate,
            MeetingAxis.abandonedUntil(session.endReason, endedAt, session.leaseUntil),
        )
    }
}
