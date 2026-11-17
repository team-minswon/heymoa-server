package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApprovalExecutionRepository
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.auth.application.exception.DesktopLoginAdmissionUnavailableException
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.note.application.exception.NoteNotFoundException
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@AgentApi
@RestController
class AgentApiFixtureController(private val executions: ObjectProvider<AgentApprovalExecutionRepository>) {
    val calls = AtomicInteger()

    @AgentRead(scope = AgentScopeTarget.NONE)
    @GetMapping("/internal/v1/test/agent-api/reads")
    fun read(@RequestParam requestedBy: String, @RequestParam turnId: String): ResponseEntity<AppResponse<Int>> =
        ResponseEntity.ok(AppResponse.success(calls.incrementAndGet()))

    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/test/agent-api/notes/{noteId}/reads")
    fun noteRead(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<Int>> = ResponseEntity.ok(AppResponse.success(calls.incrementAndGet()))

    @ApprovedAgentWrite(
        operation = AgentWriteOperation.NOTE_UPDATE,
        scope = AgentScopeTarget.NOTE,
        scopeVariable = "noteId",
    )
    @PostMapping("/internal/v1/test/agent-api/notes/{noteId}/writes")
    fun noteWrite(
        @PathVariable noteId: String,
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<Int>> = ResponseEntity.ok(AppResponse.success(calls.incrementAndGet()))

    @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE)
    @PostMapping("/internal/v1/test/agent-api/writes")
    fun write(@RequestParam approvalId: String, @RequestParam requestedBy: String): ResponseEntity<AppResponse<Int>> =
        ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(calls.incrementAndGet()))

    @Volatile
    var slowWriteGate: Gate? = null

    @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE)
    @PostMapping("/internal/v1/test/agent-api/slow-writes")
    fun slowWrite(
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<Int>> {
        val call = calls.incrementAndGet()
        slowWriteGate?.let {
            it.entered.countDown()
            it.release.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(call))
    }

    @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE)
    @PostMapping("/internal/v1/test/agent-api/failing-writes")
    fun failingWrite(
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<Int>> {
        calls.incrementAndGet()
        throw NoteNotFoundException()
    }

    @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE)
    @PostMapping("/internal/v1/test/agent-api/flaky-writes")
    fun flakyWrite(
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<Int>> {
        val call = calls.incrementAndGet()
        if (call == 1) throw DesktopLoginAdmissionUnavailableException(IllegalStateException("일시 장애"))
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(call))
    }

    @ApprovedAgentWrite(operation = AgentWriteOperation.NOTE_CREATE, scope = AgentScopeTarget.NONE, perItem = true)
    @PostMapping("/internal/v1/test/agent-api/unrecorded-batch-writes")
    fun unrecordedBatchWrite(
        @RequestParam approvalId: String,
        @RequestParam requestedBy: String,
    ): ResponseEntity<AppResponse<Int>> {
        executions.getObject().insertIfAbsent(approvalId, UNRECORDED_KEY, 201, "{}")
        return ResponseEntity.ok(AppResponse.success(calls.incrementAndGet()))
    }

    companion object {
        const val UNRECORDED_KEY = "unrecorded"

        private const val GATE_TIMEOUT_SECONDS = 10L
    }

    class Gate {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
    }
}
