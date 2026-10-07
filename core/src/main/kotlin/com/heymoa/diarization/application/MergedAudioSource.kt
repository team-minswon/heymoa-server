package com.heymoa.diarization.application

import java.io.InputStream

/**
 * 합본을 만들 때 조각을 읽는 길 (APP-419).
 *
 * `AudioObjectStore` 에 `get` 을 더하지 않고 따로 둔다 — 그쪽은 **쓰는 쪽**의 계약이고
 * 「적재를 끈 환경」이라는 개념을 갖는다. 조립은 읽기만 하고, 적재가 꺼진 환경에서는
 * 애초에 조립할 것이 없다.
 */
interface MergedAudioSource {
    /** **스트림이다.** 합본 전체를 메모리에 안 올린다 — 1시간이면 115 MB 이고 회의가 여럿이면 OOM 이다. */
    fun open(key: String): InputStream
}
