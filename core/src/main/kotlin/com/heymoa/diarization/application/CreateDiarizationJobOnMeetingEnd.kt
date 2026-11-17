package com.heymoa.diarization.application

import com.heymoa.diarization.application.event.DiarizationJobCreatedEvent
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.shared.infra.DiarizationProperties
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

@Component
class CreateDiarizationJobOnMeetingEnd(
    private val jobRepository: DiarizationJobRepository,
    private val noteRepository: NoteRepository,
    private val noteParticipantRepository: NoteParticipantRepository,
    private val properties: DiarizationProperties,
    private val events: ApplicationEventPublisher,
    private val recordingPurge: RecordingPurgeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(event: NoteMeetingEndedEvent) = createIfAudioRetained(event.noteId)

    @EventListener
    fun on(event: NoteAudioSealedAfterMeetingEndEvent) = createIfAudioRetained(event.noteId)

    private fun createIfAudioRetained(noteId: String) {
        if (!properties.pyannote.enabled) return

        val note = noteRepository.findById(noteId) ?: return
        if (!note.audioRetained) {
            log.info("화자 분리 잡 생성 건너뜀: noteId={}, reason=no_audio", noteId)
            return
        }
        jobRepository.findByNoteId(noteId)?.let { job ->
            if (job.isConcluded()) {
                recordingPurge.requestPurge(job, RecordingPurgeHandler.Cause.LATE_AUDIO)
                log.info("늦게 봉인된 회의 녹음 정리 요청 완료: noteId={}, jobId={}", noteId, job.id)
            }
            return
        }

        val participantCount = noteParticipantRepository.findAllByNoteId(noteId).size
        val job = jobRepository.save(DiarizationJob.create(noteId, participantCount))
        log.info("화자 분리 잡 생성 완료: noteId={}, jobId={}, participantCount={}", noteId, job.id, participantCount)
        events.publishEvent(DiarizationJobCreatedEvent(noteId, requireNotNull(job.id)))
    }
}
