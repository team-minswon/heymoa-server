package com.heymoa.diarization.application

import java.io.OutputStream
import java.nio.file.Path

/**
 * 합본 PCM 을 압축해 파일로 남긴다 (APP-419).
 *
 * [MergedAudioSource]·[MergedAudioStore] 와 같은 이유로 포트다 — 조립 유스케이스의 값은
 * **어디까지 갔는지 남기는 순서**에 있는데, 인코더를 직접 만들면 그 순서를 보려고 ffmpeg 이
 * 깔린 기계가 필요해진다. 인코딩 자체는 `FlacEncoderIT` 가 실물로 본다.
 */
interface MergedAudioEncoder {
    /** [feed] 가 쓰는 PCM 을 인코딩해 임시 파일에 남기고 [use] 에 넘긴다. 파일은 끝나면 지운다. */
    fun <T> encode(feed: (OutputStream) -> Unit, use: (Path) -> T): T
}
