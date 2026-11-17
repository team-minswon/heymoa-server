package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApiAccessHandler
import com.heymoa.agentchat.application.AgentApiMetrics
import com.heymoa.agentchat.application.AgentWriteGrant
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.common.presentation.api.errorTypeOf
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

/** `HandlerInterceptor` 는 컨트롤러 본문을 저장하거나 저장한 응답을 대신 돌려줄 수 없어 `@Around` 로 둡니다. */
@Aspect
@Component
class AgentApiAspect(
    private val accessHandler: AgentApiAccessHandler,
    private val runner: AgentWriteRunner,
    private val mapper: JsonMapper,
    private val metrics: AgentApiMetrics,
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

    private fun counted(operation: AgentWriteOperation, block: () -> ResponseEntity<*>): ResponseEntity<*> {
        val response = try {
            block()
        } catch (e: Exception) {
            metrics.writeFinished(
                operation,
                if (e is BaseException) errorTypeOf(e).name else AgentApiMetrics.ERROR,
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
            is JsonNode -> runCatching { mapper.treeToValue(body, AppResponse::class.java).error?.code }.getOrNull()
            else -> null
        }
        return code ?: AgentApiMetrics.ERROR
    }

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
