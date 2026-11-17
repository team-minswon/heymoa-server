package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteDeletionCleanup
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.stereotype.Component

@Component
class RecordingUsageCloseHandler(
    private val sessions: TranscriptionSessionRepository,
    private val audioObjects: AudioObjectRepository,
    private val recordingUsage: RecordingUsagePort,
) : NoteDeletionCleanup {
    fun close(session: TranscriptionSession) {
        val sessionId = requireNotNull(session.id) { "저장된 세션 ID가 없습니다." }
        recordingUsage.usagePeriodIdOf(sessionId) ?: return
        settle(session, audioObjects.findAllBySessionId(sessionId))
    }

    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        if (!recordingUsage.tracksUsage()) return
        val tracked = sessions.findAllByNoteIdOrderByStartedAt(noteId)
            .mapNotNull { session -> recordingUsage.usagePeriodIdOf(requireNotNull(session.id))?.let { it to session } }
            .sortedWith(compareBy({ it.first }, { it.second.id }))
            .map { it.second }
        if (tracked.isEmpty()) return
        val objectsBySession = audioObjects.findAllByNoteIdOrderByCapture(noteId).groupBy { it.transcriptionSessionId }
        tracked.forEach { session -> settle(session, objectsBySession[session.id].orEmpty()) }
    }

    private fun settle(session: TranscriptionSession, objects: List<AudioObject>) {
        val sessionId = requireNotNull(session.id)
        val measured = objects.takeIf {
            it.isNotEmpty()
        }?.let { AudioObject.measure(it, session.captureOriginSamples).first }
        val audioSamples = listOfNotNull(session.audioSamples, measured).maxOrNull() ?: return
        recordingUsage.settle(sessionId, audioSamples)
    }
}
