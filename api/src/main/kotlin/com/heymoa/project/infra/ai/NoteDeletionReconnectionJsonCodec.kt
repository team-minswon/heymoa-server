package com.heymoa.project.infra.ai

import com.heymoa.project.application.NoteDeletionReconnectionCodec
import com.heymoa.project.application.dto.NoteDeletionReconnectionInput
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.shared.infra.ai.heymoaAiReader
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

@Component
class NoteDeletionReconnectionJsonCodec(private val mapper: JsonMapper) : NoteDeletionReconnectionCodec {
    private val resultReader = mapper.heymoaAiReader(NoteDeletionReconnectionResult::class.java)
    override fun writeInput(input: NoteDeletionReconnectionInput): String = mapper.writeValueAsString(input)
    override fun readInput(body: String): NoteDeletionReconnectionInput = mapper.readValue(body)
    override fun writeResult(result: NoteDeletionReconnectionResult): String = mapper.writeValueAsString(result)
    override fun readResult(body: String): NoteDeletionReconnectionResult = resultReader.readValue(body)
}
