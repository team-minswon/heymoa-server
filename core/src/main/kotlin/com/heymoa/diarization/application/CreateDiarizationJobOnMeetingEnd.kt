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

/**
 * 회의가 끝나면 화자 분리 잡을 만든다 (APP-419).
 *
 * **`EndMeetingService` 를 안 고친다.** 그쪽은 `analysis` 도메인이고, 거기서 이 저장소를
 * 부르면 `Service → Service` 가 되어 도메인 둘이 서로를 물게 된다 (rule `architecture`).
 *
 * **같은 트랜잭션에서 돈다** (`AFTER_COMMIT` 이 아니다). 회의 종료가 되돌려지면 잡도 같이
 * 사라져야 하고, 중복은 `uk_diarization_jobs_note` 가 막는다.
 *
 * 잡이 이미 결과를 받은 뒤 소리가 늦게 봉인되면(종료 뒤 스트림 꼬리·S3 대조로 되살린 행) 그 녹음 삭제를 다시 요청한다. 봉인은 노트를
 * 잠근 트랜잭션이고 그 소리는 행보다 먼저 S3 에 올라가 있으니, 여기서 잡을 결과 전으로 읽었으면 뒤에 올 종결의 삭제가 그 소리까지 쓴다.
 */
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
        // **키가 비면 잡을 안 만든다.** 만들어 두면 스케줄러가 매 주기 집었다 놓기를
        // 반복하고, 나중에 키를 넣는 순간 옛 회의가 한꺼번에 조립되어 과금이 튄다
        if (!properties.pyannote.enabled) return

        val note = noteRepository.findById(noteId) ?: return
        // 소리가 하나도 안 남았으면 조립할 것이 없다. PRO-31 이전 회의가 전부 여기다
        if (!note.audioRetained) {
            log.info("화자 분리 잡 생성 건너뜀: noteId={}, reason=no_audio", noteId)
            return
        }
        jobRepository.findByNoteId(noteId)?.let { job ->
            // 결과를 받은 뒤 봉인된 소리는 화자 분리에 다시 안 쓰인다. 30일 만료를 기다리지 않고 지운다(APP-1374)
            if (job.isConcluded()) {
                recordingPurge.requestPurge(job, RecordingPurgeHandler.Cause.LATE_AUDIO)
                log.info("늦게 봉인된 회의 녹음 정리 요청 완료: noteId={}, jobId={}", noteId, job.id)
            }
            return
        }

        val participantCount = noteParticipantRepository.findAllByNoteId(noteId).size
        val job = jobRepository.save(DiarizationJob.create(noteId, participantCount))
        log.info("화자 분리 잡 생성 완료: noteId={}, jobId={}, participantCount={}", noteId, job.id, participantCount)
        // 커밋된 뒤에 조립을 깨운다 (`DiarizationAssemblyKick`). 여기서 직접 깨우면 행이 아직 안 보인다
        events.publishEvent(DiarizationJobCreatedEvent(noteId, requireNotNull(job.id)))
    }
}
