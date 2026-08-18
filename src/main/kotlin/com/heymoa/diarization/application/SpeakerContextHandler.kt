package com.heymoa.diarization.application

import com.heymoa.transcription.application.dto.NoteTranscript
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 분석 요청에 실을 화자 정보를 만든다 (APP-421).
 *
 * **셋을 가르는 이유는 품질이 아니라 거짓 방지다.** 화자 없는 전사에 「담당자를 포함해
 * 실행 항목을 뽑아라」 하면 모델이 **맥락에서 담당자를 지어낸다** — 「배포는 제가 할게요」의
 * 「제가」가 누군지 모르는데 이름을 단다.
 *
 * > **틀린 담당자가 박히는 것이 담당자가 비는 것보다 나쁘다.**
 */
@Component
class SpeakerContextHandler(private val diarizationView: DiarizationViewHandler) {
    @Transactional(readOnly = true)
    fun of(noteId: String): SpeakerContext {
        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED || diarization.speakers.isEmpty()) {
            return SpeakerContext(State.NONE, emptyMap())
        }
        val names = diarization.speakers.associate { speaker ->
            // 이름이 있으면 이름, 없으면 라벨. **라벨도 값이 있다** — 실행 항목에 `화자 B` 가
            // 담기면 나중에 사람이 이름을 붙이는 순간 채워지고, 그게 붙일 이유가 된다
            speaker.label to (speaker.assignedName ?: "화자 ${speaker.label}")
        }
        // **일부만 이름이 붙어도 상태를 안 낮춘다.** 「전원 확인」으로 좁히면 외부 참석자가
        // 낀 회의가 영영 LABELED 에 갇힌다 — 고객 인터뷰가 전부 그렇다
        val state = if (diarization.speakers.any { it.assignedName != null }) State.NAMED else State.LABELED
        return SpeakerContext(state, names)
    }

    data class SpeakerContext(val state: State, val namesByLabel: Map<String, String>) {
        /** 분리 전이면 **키를 아예 뺀다.** `null` 은 ai 쪽에서 문자열 `"null"` 이 된다. */
        fun nameOf(label: String?): String? = label?.let { namesByLabel[it] }
    }

    enum class State { NONE, LABELED, NAMED }
}
