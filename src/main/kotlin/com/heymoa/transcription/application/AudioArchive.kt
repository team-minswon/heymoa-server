package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.AudioFormat

interface AudioArchive {
    fun open(sessionId: String, audioFormat: AudioFormat): AudioArchiveSink
}
