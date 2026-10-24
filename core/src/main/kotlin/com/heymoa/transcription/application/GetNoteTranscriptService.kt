package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.NoteTranscript
import com.heymoa.transcription.domain.AudioGaps
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.MeetingAxis
import com.heymoa.transcription.domain.TranscriptGaps
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class GetNoteTranscriptService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptQueryDao: TranscriptQueryDao,
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val diarizationView: TranscriptDiarizationReader,
    private val transcriptGapRepository: TranscriptGapRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): NoteTranscript {
        val note = noteAccessHandler.requireNoteMember(userId, noteId)
        val now = clock.instant()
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
                    ?.let { session.recordedDurationMsAt(now) },
            )
        }

        val segments = transcriptQueryDao.findAllByNoteId(noteId)
        return NoteTranscript(
            recording = NoteTranscript.Recording(
                // 세션이 하나도 없으면 회의 축이 아직 없다. 노트가 만들어진 시각으로 답한다 —
                // 화면이 원점 없이는 아무것도 못 그리고, 그 노트에는 그릴 것도 없다.
                startedAt = views.firstOrNull()?.anchorAt ?: requireNotNull(note.createdAt) { "저장된 노트의 생성 시각이 없습니다." },
                seal = note.recordingSeal,
                durationMs = MeetingAxis.lengthMs(sessions.mapNotNull { it.axisSpan() }, now),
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
}
