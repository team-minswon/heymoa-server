package com.heymoa.transcription.application

import com.heymoa.billing.application.RecordingUsagePort
import com.heymoa.note.application.NoteDeletionCleanup
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.TranscriptionSession
import org.springframework.stereotype.Component

/**
 * 세션이 끝나는 자리에서 녹음 사용량을 닫는 한 길(APP-1562). 세션이 닫힐 때(완료·중단·만료·워치독)와 노트를 지우기 직전, 같은 트랜잭션에서
 * 부른다. 저장된 오디오 행을 봉인과 같은 계산([AudioObject.measure])으로 **다시 재어** 저장된 봉인값과 큰 쪽을 절댓값으로 정산한다. 오디오도
 * 봉인값도 없으면 셀 것이 없다. 정산이 멱등·단조라 이미 정산된 세션에 다시 와도 늘어난 만큼만 센다.
 *
 * 다시 재는 까닭: stop 의 봉인이 커밋된 뒤 완료 전에 죽고 재부착해 오디오를 더 저장한 ACTIVE 세션은 워치독이 닫을 때 봉인값이 이미 있어
 * `sealFromLeftovers` 를 건너뛴다. 봉인값(`audio_samples`)은 녹음 본체의 값이라 여기서 바꾸지 않고 사용량만 실제 길이를 센다. 노트 삭제는
 * 세션·오디오 행이 곧 CASCADE 로 사라지므로 여기서 안 세면 녹음 중·봉인 전 사용량이 영영 안 남는다(녹음 → 종료 전 삭제로 한도 우회).
 *
 * 잠금: 부르는 쪽이 노트를 쥐고 있다(닫힘은 노트 → 세션, 삭제는 프로젝트 → 노트). 노트 잠금 뒤에 줄 선 봉인·재봉인·완료는 깨면 세션이 없어
 * 건너뛴다. 사용량은 기간 잔고 → 사용 기록을 잠그고 workspace 는 잠그지 않는다.
 *
 * 무엇을 정산하나: 봉인([RecordingUsagePort.settle])과 같은 규칙이다. 집행 목록이 비면(운영 기본) SQL 이 하나도 없고, 비어 있지 않으면 사용
 * 기록 행이 있는 세션만 정산한다 — 지금 집행 대상인지는 보지 않는다(집행 목록에서 뺀 공간의 녹음도 실제 길이를 센다). 행이 없는
 * 세션(집행 밖·집행 전 시작)은 오디오를 읽지 않는다.
 *
 * shortcut: 삭제 직전 정산 뒤 S3 에 늦게 올라와 행이 생긴 오디오는 세지 않는다(세션이 없어 재봉인도 없다). 늦은 행 비율이 문제가 되면 삭제 전 대조를 붙인다.
 */
@Component
class RecordingUsageCloseHandler(
    private val sessions: TranscriptionSessionRepository,
    private val audioObjects: AudioObjectRepository,
    private val recordingUsage: RecordingUsagePort,
) : NoteDeletionCleanup {
    /** 닫힌 세션 하나. */
    fun close(session: TranscriptionSession) {
        val sessionId = requireNotNull(session.id) { "저장된 세션 ID가 없습니다." }
        recordingUsage.usagePeriodIdOf(sessionId) ?: return
        settle(session, audioObjects.findAllBySessionId(sessionId))
    }

    /**
     * 지우기 직전의 노트. 정산은 세션마다 그 세션의 기간 잔고 행을 먼저 잠그므로 **기간 잔고 id 순(같은 기간 안에서는 세션 id 순)** 으로
     * 정산한다. 세션 id 순은 기간 순이 아니다 — 같은 달에 Free → Pro → (환불) → Free 로 바뀐 공간에서는 노트 A 가 [Free, Pro], 노트 B 가
     * [Pro, Free] 순이 되어 두 삭제가 잔고 행을 반대 순서로 잠가 교착할 수 있었다.
     */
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
