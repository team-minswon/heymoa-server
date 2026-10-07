package com.heymoa.diarization.application

import com.heymoa.diarization.domain.MergePlan
import com.heymoa.transcription.application.AudioObjectRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.AudioObject
import com.heymoa.transcription.domain.CaptureContract
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 노트 하나의 [MergePlan] 을 만든다 (APP-419).
 *
 * **조립도 결과 수신도 같은 계획을 본다.** 제출할 때 만든 계획과 결과를 되짚을 때 만든
 * 계획이 다르면 좌표가 틀리는데, 입력(세션·조각)이 불변이라 언제 만들어도 같은 것이 나온다.
 * 그래서 계획을 저장하지 않는다.
 */
@Component
class MergePlanFactory(
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
) {
    /** @return 소리가 하나도 없으면 `null`. 조립할 것이 없는 회의다. */
    @Transactional(readOnly = true)
    fun of(noteId: String): MergePlan? {
        val objectsBySession = AudioObject.retain(audioObjectRepository.findAllByNoteIdOrderByCapture(noteId))
            .groupBy { it.source.transcriptionSessionId }
        val parts = sessionRepository.findAllByNoteIdOrderByStartedAt(noteId).mapNotNull { session ->
            val id = session.id ?: return@mapNotNull null
            MergePlan.Part(
                transcriptionSessionId = id,
                // 활성화 전에 죽은 세션은 축에 자리가 없다
                noteOffsetMs = session.noteOffsetMs ?: return@mapNotNull null,
                pieces = objectsBySession[id].orEmpty().map {
                    MergePlan.Piece(
                        s3Key = it.source.s3Key,
                        captureStartSamples = it.captureStartSamples,
                        samples = it.samples,
                        offsetSamples = it.offsetSamples,
                        objectSamples = it.source.bytes / CaptureContract.BYTES_PER_SAMPLE,
                    )
                },
                captureOriginSamples = session.captureOriginSamples,
            )
        }
        return runCatching { MergePlan.of(parts) }.getOrNull()
    }
}
