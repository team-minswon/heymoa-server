package com.heymoa.diarization.application

import java.io.OutputStream
import java.nio.file.Path

interface MergedAudioEncoder {
    /** [use] 가 끝나면 임시 파일을 지웁니다. */
    fun <T> encode(feed: (OutputStream) -> Unit, use: (Path) -> T): T
}
