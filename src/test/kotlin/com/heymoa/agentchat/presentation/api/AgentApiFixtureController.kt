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

/**
 * 가드를 보는 검사 전용 `@AgentApi` 컨트롤러. 운영 코드에 시험용 경로를 두지 않으려고 test 스코프에 둡니다 —
 * `@SpringBootTest` 가 `com.heymoa` 를 훑으므로 그대로 뜹니다. 의존이 없어 Docs 슬라이스에도 목이 필요 없습니다.
 *
 * 서비스 대신 [calls] 를 셉니다. 가드가 막았으면 안 오르고, 재생했으면 안 오릅니다.
 * 저장소는 [ObjectProvider] 로 받습니다 — Docs 슬라이스에는 없지만 그 슬라이스는 이 경로를 부르지 않습니다.
 */
@AgentApi
@RestController
class AgentApiFixtureController(private val executions: ObjectProvider<AgentApprovalExecutionRepository>) {
    val calls = AtomicInteger()

    @AgentRead(scope = AgentScopeTarget.NONE)
    @GetMapping("/internal/v1/test/agent-api/reads")
    fun read(@RequestParam requestedBy: String, @RequestParam turnId: String): ResponseEntity<AppResponse<Int>> =
        ResponseEntity.ok(AppResponse.success(calls.incrementAndGet()))

    /** 카드 범위를 노트로 판정하는 읽기. 범위 밖이면 가드가 막아 [calls] 가 안 오릅니다. */
    @AgentRead(scope = AgentScopeTarget.NOTE, scopeVariable = "noteId")
    @GetMapping("/internal/v1/test/agent-api/notes/{noteId}/reads")
    fun noteRead(
        @PathVariable noteId: String,
        @RequestParam requestedBy: String,
        @RequestParam turnId: String,
    ): ResponseEntity<AppResponse<Int>> = ResponseEntity.ok(AppResponse.success(calls.incrementAndGet()))

    /** 카드 범위를 노트로 판정하는 쓰기. 범위 밖이면 가드가 막아 [calls] 가 안 오릅니다. */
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

    /** 시험이 걸어 두면 [slowWrite] 가 들어왔다고 알린 뒤 시험이 열 때까지 붙듭니다. 안 걸면 바로 지나갑니다. */
    @Volatile
    var slowWriteGate: Gate? = null

    /** 서비스가 도는 사이 같은 요청이 하나 더 들어오게, [slowWriteGate] 가 열릴 때까지 붙듭니다. */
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

    /** 첫 호출은 일시 장애(503)로 실패하고 다음부터 성공합니다. 5xx 를 실행 기록에 남기지 않는지 봅니다. */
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

    /**
     * 항목별 쓰기라고 표시해 놓고 항목 실행 기록([AgentWriteRunner.each])을 거치지 않고 바로 쓰는 잘못된 경로. 쓴 행이
     * 남지 않고 요청이 실패해야 합니다.
     */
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
        /** [unrecordedBatchWrite] 가 기록 없이 쓰는 행의 키. */
        const val UNRECORDED_KEY = "unrecorded"

        private const val GATE_TIMEOUT_SECONDS = 10L
    }

    /** 첫 요청이 서비스 안에 들어왔다([entered])와 내보내도 된다([release])를 시험과 주고받습니다. */
    class Gate {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
    }
}
