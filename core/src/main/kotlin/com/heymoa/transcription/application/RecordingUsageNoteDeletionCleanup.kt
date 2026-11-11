package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteDeletionCleanup
import com.heymoa.transcription.domain.AudioObject
import org.springframework.stereotype.Component

/**
 * 노트를 지우기 직전, 같은 트랜잭션에서 그 노트의 모든 세션 사용량을 닫는다(APP-1562). 세션·오디오 행은 곧 CASCADE 로 사라지므로 녹음 중이거나
 * 봉인 전인 세션을 여기서 안 세면 사용량이 영영 안 남고(녹음 → 종료 전 삭제로 한도 우회) 시작 때의 예약도 남는다.
 *
 * 봉인된 세션은 저장된 `audio_samples`, 아니면 서버에 영속된 오디오 행으로 봉인과 같은 계산([AudioObject.measure])을 해 절댓값으로 정산하고 예약을
 * 모두 푼다. 오디오가 없으면 예약만 푼다. 정산이 멱등·단조라 이미 봉인·정산된 세션은 바뀌지 않는다.
 *
 * 잠금: 삭제가 프로젝트 → 노트를 쥔 채 부르므로 노트 → 세션을 잠그는 봉인·재봉인·완료는 삭제 뒤에 줄 서고, 깨면 세션이 없어 건너뛴다.
 * 세션 행은 따로 잠그지 않는다 — `audio_samples` 를 바꾸는 길이 모두 노트를 먼저 잠근다. 사용량은 세션 id 순(시작 순 ≈ 기간 순)으로 기간 잔고 →
 * 사용 기록을 잠근다. workspace 는 잠그지 않는다. 집행 대상이 아닌 공간은 세션·오디오를 읽지도 않는다.
 *
 * shortcut: 정산 뒤 S3 에 늦게 올라와 행이 생긴 오디오는 세지 않는다(세션이 없어 재봉인도 없다). 늦은 행 비율이 문제가 되면 삭제 전 대조를 붙인다.
 */
@Component
class RecordingUsageNoteDeletionCleanup(
    private val sessions: TranscriptionSessionRepository,
    private val audioObjects: AudioObjectRepository,
    private val recordingUsage: RecordingUsagePort,
) : NoteDeletionCleanup {
    override fun deleteReferences(noteId: String, projectId: String, requestedBy: String) {
        if (!recordingUsage.enforcesProject(projectId)) return
        val objectsBySession = audioObjects.findAllByNoteIdOrderByCapture(noteId).groupBy { it.transcriptionSessionId }
        sessions.findAllByNoteIdOrderByStartedAt(noteId).sortedBy { it.id }.forEach { session ->
            val sessionId = requireNotNull(session.id)
            val audioSamples = session.audioSamples
                ?: objectsBySession[sessionId]?.let { AudioObject.measure(it, session.captureOriginSamples).first }
            if (audioSamples == null) {
                recordingUsage.release(sessionId)
            } else {
                recordingUsage.settle(sessionId, projectId, audioSamples, closed = true)
            }
        }
    }
}
