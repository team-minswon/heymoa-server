package com.heymoa.diarization.application

import java.nio.file.Path
import java.time.Duration

interface MergedAudioStore {
    fun upload(key: String, file: Path): String

    fun presignedGetUrl(key: String, ttl: Duration): String

    /** 없는 키를 지워도 성공합니다. */
    fun delete(key: String)
}
