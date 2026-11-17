package com.heymoa.diarization.application

import java.io.InputStream

interface MergedAudioSource {
    fun open(key: String): InputStream
}
