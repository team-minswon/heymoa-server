package com.heymoa.project.presentation.api

import com.heymoa.project.application.GetNoteDeletionReconnectionService
import com.heymoa.project.application.NoteDeletionReconnectionCodec
import com.heymoa.project.application.ReceiveNoteDeletionReconnectionService
import com.heymoa.shared.infra.ai.receivedAiResult
import jakarta.validation.Validator
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class NoteDeletionReconnectionController(
    private val getInput: GetNoteDeletionReconnectionService,
    private val receive: ReceiveNoteDeletionReconnectionService,
    private val codec: NoteDeletionReconnectionCodec,
    private val validator: Validator,
) {
    /** 기존 분석 claim-check처럼 보관한 JSON 입력을 봉투 없이 그대로 돌려줍니다. */
    @GetMapping("/internal/v1/note-deletion-reconnections/{requestId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(@PathVariable requestId: String): ResponseEntity<String> {
        val input = getInput(requestId)
        return ResponseEntity.ok(input)
    }

    @PostMapping(
        "/internal/v1/callbacks/note-deletion-reconnections/{requestId}",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun callback(@PathVariable requestId: String, @RequestBody body: String): ResponseEntity<Void> {
        receive(requestId, receivedAiResult(requestId, validator) { codec.readResult(body) })
        return ResponseEntity.noContent().build()
    }
}
