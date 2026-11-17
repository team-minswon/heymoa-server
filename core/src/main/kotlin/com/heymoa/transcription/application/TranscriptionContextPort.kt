package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptionContext

/** 던져도 되지만 부르는 쪽이 삼킵니다 — 맥락을 못 만들었다고 녹음이 시작되지 않아서는 안 됩니다. */
interface TranscriptionContextPort {
    fun contextOf(noteId: String): TranscriptionContext
}
