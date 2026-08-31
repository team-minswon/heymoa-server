package com.heymoa.diarization.application

import com.heymoa.note.application.NoteParticipantHandler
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
class SpeakerContextHandler(
    private val diarizationView: DiarizationViewHandler,
    private val participantHandler: NoteParticipantHandler,
) {
    /**
     * @param overriddenParticipantIds 발화 단위로 화자가 지정된 참여 기록들 (V41). 이 값이
     *   [State] 판정에 들어가야, 라벨에는 아무 이름도 없지만 몇 줄이 사람 이름으로 나가는
     *   회의가 `LABELED` 로 잘못 내려가지 않는다.
     */
    @Transactional(readOnly = true)
    fun of(noteId: String, overriddenParticipantIds: Set<String> = emptySet()): SpeakerContext {
        val diarization = diarizationView.of(noteId)
        if (diarization.status != NoteTranscript.Diarization.Status.MAPPED || diarization.speakers.isEmpty()) {
            return SpeakerContext(State.NONE, emptyMap(), emptyMap())
        }
        val names = diarization.speakers.associate { speaker ->
            // 이름이 있으면 이름, 없으면 라벨. **라벨도 값이 있다** — 실행 항목에 `화자 B` 가
            // 담기면 나중에 사람이 이름을 붙이는 순간 채워지고, 그게 붙일 이유가 된다
            speaker.label to (speaker.assignedName ?: "화자 ${speaker.label}")
        }
        // **발화 단위 지정은 라벨을 이긴다** (V41). 그 사람이 어느 라벨에도 안 붙어 있을 수
        // 있어 화자 목록으로는 이름을 못 찾는다 — 참여자 목록에서 가져온다.
        val namesByParticipantId = participantHandler.resolve(noteId)
            .associate { it.participantId to it.name }
        // **일부만 이름이 붙어도 상태를 안 낮춘다.** 「전원 확인」으로 좁히면 외부 참석자가
        // 낀 회의가 영영 LABELED 에 갇힌다 — 고객 인터뷰가 전부 그렇다
        val named = diarization.speakers.any { it.assignedName != null } ||
            overriddenParticipantIds.any { namesByParticipantId.containsKey(it) }
        return SpeakerContext(
            if (named) State.NAMED else State.LABELED,
            names,
            namesByParticipantId,
        )
    }

    data class SpeakerContext(
        val state: State,
        val namesByLabel: Map<String, String>,
        val namesByParticipantId: Map<String, String> = emptyMap(),
    ) {
        /**
         * 분리 전이면 **키를 아예 뺀다.** `null` 은 ai 쪽에서 문자열 `"null"` 이 된다.
         *
         * [assignedParticipantId]가 있으면 **라벨을 이긴다** (V41) — 더 좁은 범위를 사람이
         * 나중에 골랐다는 뜻이다. 전사 화면·복사본과 같은 규칙이라, 안 맞추면 사람이 화면에서
         * 고친 담당자가 요약에만 옛 이름으로 박힌다.
         */
        fun nameOf(label: String?, assignedParticipantId: String? = null): String? =
            assignedParticipantId?.let { namesByParticipantId[it] } ?: label?.let { namesByLabel[it] }
    }

    enum class State { NONE, LABELED, NAMED }
}
