package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentApiAccessHandler
import com.heymoa.agentchat.domain.AgentApprovalExecution
import com.heymoa.agentchat.domain.AgentScopeTarget
import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.agentchat.infra.AgentApiMetrics
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import org.aspectj.lang.ProceedingJoinPoint
import org.aspectj.lang.annotation.Around
import org.aspectj.lang.annotation.Aspect
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import org.springframework.web.servlet.HandlerMapping
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.security.MessageDigest
import java.util.HexFormat

/**
 * 에이전트 내부 경로의 가드 한 곳. spec 은 「인터셉터」라 적었지만 `HandlerInterceptor` 는 컨트롤러가 돌려준
 * 본문을 저장하거나 저장한 응답을 대신 돌려줄 수 없어 `@Around` 로 둔다.
 *
 * 쓰기 순서는 spec 의 1~6 이다: 승인 검사(1~4, [AgentApiAccessHandler]) → 실행 기록이 있으면 재생(5) →
 * 키를 잡고 같은 트랜잭션에서 서비스 호출, 응답 저장(6). 5·6 은 [AgentWriteRunner.once] 가 한다. 항목별 일괄 쓰기
 * (`perItem`)는 승인만 여기서 한 번 보고, 5·6 은 컨트롤러가 [AgentWriteRunner.each] 로 항목마다 돌린다 — 컨트롤러는
 * [AgentWriteRunner.perItem] 의 되돌리는 트랜잭션 안에서 돌아, 항목 실행 기록을 거치지 않은 쓰기는 남지 않는다.
 *
 * 승인 하나는 요청 하나다. 1~4 와 카드 범위 검사 뒤에 요청 지문으로 승인을 묶어, 같은 승인으로 오는 다른 요청은 재생 대신
 * 거절한다. 범위 판정 대상의 값은 애너테이션이 가리키는 경로 변수에서 읽는다.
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
            request.getParameter(TURN_ID),
            request.getParameter(REQUESTED_BY),
            read.scope,
            pathVariable(request, read.scopeVariable),
        )
        return joinPoint.proceed()
    }

    @Around(value = "@annotation(write)", argNames = "joinPoint,write")
    fun guardWrite(joinPoint: ProceedingJoinPoint, write: ApprovedAgentWrite): Any? {
        val request = currentRequest()
        return counted(write.operation) {
            val approval = accessHandler.requireApprovedWrite(
                request.getParameter(APPROVAL_ID),
                request.getParameter(REQUESTED_BY),
                write.operation,
                fingerprint(write, request, joinPoint.args),
                // 항목별 쓰기는 대상이 항목에 있어 [AgentWriteRunner.each] 가 항목마다 본다
                if (write.perItem) AgentScopeTarget.NONE else write.scope,
                pathVariable(request, write.scopeVariable),
            )
            if (write.perItem) {
                // 가드가 승인의 턴이 살아 있는 턴인지 봤으니 비어 있지 않다
                val turnId = checkNotNull(approval.turnId)
                runner.perItem(approval.id, turnId, write.scope, request) { joinPoint.proceed() as ResponseEntity<*> }
            } else {
                runner.once(approval.id, AgentApprovalExecution.SINGLE_ITEM_KEY, request) {
                    joinPoint.proceed() as ResponseEntity<*>
                }
            }
        }
    }

    /** 승인 거절은 [AgentApiAccessHandler] 가 던지는 예외로 나가므로 가드 거절도 여기서 센다. */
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
        val body = response.body
        val code = when (body) {
            is AppResponse<*> -> body.error?.code
            is JsonNode -> body.path("error").path("code").asText(null)
            else -> null
        }
        return code ?: AgentApiMetrics.ERROR
    }

    /**
     * 승인을 묶는 요청 지문. 작업·메서드·경로(경로 변수 포함)와 컨트롤러가 받은 인자(본문은 읽은 DTO)의 SHA-256 이다.
     * 본문을 바이트가 아니라 읽은 값으로 보므로 공백·키 순서가 다른 같은 요청은 같은 지문이다.
     */
    private fun fingerprint(write: ApprovedAgentWrite, request: HttpServletRequest, args: Array<Any?>): String {
        val text = "${write.operation}\n${request.method} ${request.requestURI}\n${mapper.writeValueAsString(args)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return HexFormat.of().formatHex(digest)
    }

    private fun pathVariable(request: HttpServletRequest, name: String): String? {
        if (name.isEmpty()) return null
        @Suppress("UNCHECKED_CAST")
        val variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) as Map<String, String>?
        return variables?.get(name)
    }

    private fun currentRequest(): HttpServletRequest =
        (RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes).request

    private companion object {
        const val APPROVAL_ID = "approvalId"
        const val REQUESTED_BY = "requestedBy"
        const val TURN_ID = "turnId"
    }
}
