package com.heymoa.project.application

import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult

interface NoteDeletionReconnectionCodec {
    fun writeInput(input: NoteDeletionReconnectionInput): String
    fun readInput(body: String): NoteDeletionReconnectionInput
    fun writeResult(result: NoteDeletionReconnectionResult): String
    fun readResult(body: String): NoteDeletionReconnectionResult
}
