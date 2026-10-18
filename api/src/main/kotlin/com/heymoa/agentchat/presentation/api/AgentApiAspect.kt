package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApiAccessHandler
import com.heymoa.agentchat.application.AgentApiMetrics
import com.heymoa.agentchat.application.AgentWriteGrant
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.shared.domain.BaseException
import jakarta.servlet.http.HttpServletRequest
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.servlet.HandlerMapping
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.util.HexFormat

/**
 * 에이전트 내부 경로의 가드 한 곳입니다. spec 은 「인터셉터」라 적었지만 `HandlerInterceptor` 는 컨트롤러가 돌려준
 * 본문을 저장하거나 저장한 응답을 대신 돌려줄 수 없어 `@Around` 로 둡니다.
 *
 * 쓰기 순서는 spec 의 1~6 입니다: 승인 검사(1~4, [AgentApiAccessHandler]) → 실행 기록이 있으면 재생(5) →
 * 키를 잡고 같은 트랜잭션에서 서비스 호출, 응답 저장(6). 5·6 은 [AgentWriteRunner.once] 가 합니다. 항목별 일괄 쓰기
 * (`perItem`)는 승인만 여기서 한 번 보고, 5·6 은 컨트롤러가 [AgentWriteRunner.each] 로 항목마다 돌립니다 — 컨트롤러는
 * [AgentWriteRunner.perItem] 의 되돌리는 트랜잭션 안에서 돌아, 항목 실행 기록을 거치지 않은 쓰기는 남지 않습니다.
 *
 * 승인 하나는 요청 하나입니다. 1~4 와 대화 워크스페이스·카드 범위 검사 뒤에 요청 지문으로 승인을 묶어, 같은 승인으로 오는 다른 요청은
 * 재생 대신 거절합니다. 범위 판정 대상의 값은 애너테이션이 가리키는 경로 변수에서 읽습니다.
 */
@Aspect
@Component
class AgentApiAspect(
    private val accessHandler: AgentApiAccessHandler,
    private val runner: AgentWriteRunner,
    private val mapper: JsonMapper,
    private val metrics: AgentApiMetrics,
    private val exceptionHandler: GlobalExceptionHandler,
) {
    @Around(value = "@annotation(read)", argNames = "joinPoint,read")
    fun guardRead(joinPoint: ProceedingJoinPoint, read: AgentRead): Any? {
        val request = currentRequest()
        accessHandler.requireLiveTurnOwner(
            request.getParameterValues(TURN_ID)?.singleOrNull(),
            request.getParameterValues(REQUESTED_BY)?.singleOrNull(),
            read.scope,
            pathVariable(request, read.scopeVariable),
        )
        return joinPoint.proceed()
    }

    @Around(value = "@annotation(write)", argNames = "joinPoint,write")
    fun guardWrite(joinPoint: ProceedingJoinPoint, write: ApprovedAgentWrite): Any? {
        val request = currentRequest()
        val (scope, scopeTargetId) = guardedTarget(write, request)
        return counted(write.operation) {
            val grant = accessHandler.requireApprovedWrite(
                request.getParameter(APPROVAL_ID),
                request.getParameter(REQUESTED_BY),
                write.operation,
                fingerprint(write, request, joinPoint.args),
                scope,
                scopeTargetId,
            )
            if (write.perItem) writePerItem(grant, write, request, joinPoint) else writeOnce(grant, request, joinPoint)
        }
    }

    /**
     * 가드가 승인과 함께 판정할 대상입니다. 항목별 쓰기는 대상이 항목에 있어 [AgentWriteRunner.each] 가 항목마다 보고, 여기서는
     * 경로의 워크스페이스가 대화 워크스페이스인지만 봅니다(경로에 없으면 보지 않습니다). 항목 판정도 대화 워크스페이스로 하므로
     * 겹쳐 지키는 것이고, 어긋난 경로는 승인을 묶기 전에 요청 전체가 거절됩니다.
     */
    private fun guardedTarget(write: ApprovedAgentWrite, request: HttpServletRequest): Pair<AgentScopeTarget, String?> {
        if (!write.perItem) return write.scope to pathVariable(request, write.scopeVariable)
        val workspaceId = pathVariable(request, WORKSPACE_ID) ?: return AgentScopeTarget.NONE to null
        return AgentScopeTarget.WORKSPACE to workspaceId
    }

    private fun writePerItem(
        grant: AgentWriteGrant,
        write: ApprovedAgentWrite,
        request: HttpServletRequest,
        joinPoint: ProceedingJoinPoint,
    ): ResponseEntity<*> = runner.perItem(grant, write.scope, request) { joinPoint.proceed() as ResponseEntity<*> }

    private fun writeOnce(
        grant: AgentWriteGrant,
        request: HttpServletRequest,
        joinPoint: ProceedingJoinPoint,
    ): ResponseEntity<*> = runner.once(grant.approvalId, AgentApprovalExecution.SINGLE_ITEM_KEY, request) {
        joinPoint.proceed() as ResponseEntity<*>
    }

    /** 승인 거절은 [AgentApiAccessHandler] 가 던지는 예외로 나가므로 가드 거절도 여기서 셉니다. */
    private fun counted(operation: AgentWriteOperation, block: () -> ResponseEntity<*>): ResponseEntity<*> {
        val response = try {
            block()
        } catch (e: Exception) {
            metrics.writeFinished(
                operation,
                if (e is BaseException) exceptionHandler.errorTypeOf(e).name else AgentApiMetrics.ERROR,
            )
            throw e
        }
        metrics.writeFinished(operation, outcomeOf(response))
        return response
    }

    private fun outcomeOf(response: ResponseEntity<*>): String {
        if (response.statusCode.is2xxSuccessful) return AgentApiMetrics.SUCCESS
        val code = when (val body = response.body) {
            is AppResponse<*> -> body.error?.code

            // 재생한 응답은 저장해 둔 `AppResponse` JSON 이라 같은 봉투로 읽습니다. 못 읽는 모양이면 지표만 error 로 세고 응답은 그대로 돌려줍니다
            is JsonNode -> runCatching { mapper.treeToValue(body, AppResponse::class.java).error?.code }.getOrNull()

            else -> null
        }
        return code ?: AgentApiMetrics.ERROR
    }

    /**
     * 승인을 묶는 요청 지문입니다. 작업·메서드·경로(경로 변수 포함)와 컨트롤러가 받은 인자(본문은 읽은 DTO)의
     * [ToolApproval.REQUEST_HASH_ALGORITHM] 다이제스트입니다. 본문을 바이트가 아니라 읽은 값으로 보므로 공백·키 순서가 다른 같은
     * 요청은 같은 지문입니다.
     */
    private fun fingerprint(write: ApprovedAgentWrite, request: HttpServletRequest, args: Array<Any?>): String {
        val text = "${write.operation}\n${request.method} ${request.requestURI}\n${mapper.writeValueAsString(args)}"
        val digest = MessageDigest.getInstance(
            ToolApproval.REQUEST_HASH_ALGORITHM,
        ).digest(text.toByteArray(Charsets.UTF_8))
        return HexFormat.of().formatHex(digest)
    }

    private fun pathVariable(request: HttpServletRequest, name: String): String? {
        if (name.isEmpty()) return null
        @Suppress("UNCHECKED_CAST")
        val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as Map<String, String>?
        return variables?.get(name)
    }

    private companion object {
        const val APPROVAL_ID = "approvalId"
        const val REQUESTED_BY = "requestedBy"
        const val TURN_ID = "turnId"
        const val WORKSPACE_ID = "workspaceId"
    }
}
