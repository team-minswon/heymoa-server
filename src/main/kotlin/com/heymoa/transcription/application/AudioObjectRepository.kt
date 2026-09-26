package com.heymoa.transcription.application

import com.heymoa.transcription.domain.AudioObject

interface AudioObjectRepository {
    fun save(audioObject: AudioObject): AudioObject

    /** 이 세션의 첫 조각이 실린 오브젝트의 캡처 시작. 세션의 캡처 원점이다. 없으면 null. */
    fun captureOriginSamples(transcriptionSessionId: String): Long?

    /** 이 세션의 오브젝트 전부. 부착 둘이 같은 조각을 올렸으면 둘 다 있다 — 합본은 [AudioObject.retain] 으로 고른다. */
    fun findAllBySessionId(transcriptionSessionId: String): List<AudioObject>

    /** 이 노트에 적재된 소리가 하나라도 있나. 회의 종료가 「소리 없음」을 잘못 판정하지 않게 본다. */
    fun existsByNoteId(noteId: String): Boolean

    /** 세션 순서 → 캡처 순서로. 겹친 부착의 것도 다 온다 — [AudioObject.retain] 으로 고른다. */
    fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObject>
}
