package com.heymoa.diarization.application

import com.heymoa.diarization.application.dto.DiarizationJobStatusProjection
import com.heymoa.diarization.application.dto.SpeakerSegmentProjection
import com.heymoa.diarization.application.dto.SpeakerTurnProjection

/**
 * 화자 패널 하나가 읽는 전부. **엔티티를 하나도 안 만든다** — 셋 다 화면이 쓰는 열만 뽑는다
 * (APP-680 · APP-682).
 */
interface DiarizationViewQueryDao {
    /** 화자가 붙은 발화만. 안 붙은 것은 패널이 안 세므로 DB 에서 거른다. */
    fun labeledSegments(noteId: String): List<SpeakerSegmentProjection>

    /** 잡의 상태 셋. 엔티티로 읽으면 `@EntityGraph` 가 안 쓰는 `mappings` 까지 끌고 온다. */
    fun jobStatus(noteId: String): DiarizationJobStatusProjection?

    /** 말한 시간을 재는 데 쓰는 셋. 회의 축 순서다. */
    fun turns(diarizationJobId: String): List<SpeakerTurnProjection>
}
