package com.heymoa.transcription.application.dto

data class HandoverCut(val cutMs: Long, val tail: String, val atEnd: Boolean = false)
