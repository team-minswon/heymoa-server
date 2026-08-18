package com.heymoa.note.domain

/**
 * 회의가 끝났을 때 **「이 회의는 이렇게 구성됐다」를 굳힌 것** (APP-414).
 *
 * 스냅샷이 아니라 **판정**이다 — `audio_objects` 가 불변이라 다시 읽으면 같은 답이고,
 * 봉인은 「이제 그만 기다린다」는 선언이다. 그래서 매니페스트를 따로 두지 않는다.
 */
enum class RecordingSeal {
    /** 브라우저가 말한 마지막 조각까지 서버가 다 받았다. */
    COMPLETE,

    /** 못 받은 것이 있다. **잘렸다는 사실이 PRO-32 로 전달된다.** */
    TRUNCATED,
}
