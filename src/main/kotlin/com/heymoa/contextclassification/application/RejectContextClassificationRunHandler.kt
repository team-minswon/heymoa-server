package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class RejectContextClassificationRunHandler(
    private val repository: ContextClassificationRunRepository,
    private val objectMapper: ObjectMapper,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(
        runKey: String,
        rejection: ContextTerminalRejection,
        reason: ContextApplyRejectReason? = null,
    ): ContextTerminalReplayException {
        val run = checkNotNull(repository.findByRunKeyForUpdate(runKey))
        if (run.status == ContextClassificationRunStatus.IN_PROGRESS) {
            val body = objectMapper.writeValueAsString(
                TerminalErrorResponse(
                    error = TerminalErrorBody(rejection.errorCode, rejection.message),
                ),
            )
            run.reject(
                rejection.runStatus,
                rejection.httpStatus,
                rejection.errorCode,
                body,
                reason?.name,
            )
            // 거절은 ai 가 재시도할지 포기할지를 가르는 지점이다. GlobalExceptionHandler 는
            // 예외 이름만 남기므로 여기서 어느 노트·run 인지를 남긴다. reason 은 응답에 안
            // 싣는 사유 식별자다 (APP-507) — 이 로그와 저장 행이 유일한 관측 지점이다.
            log.warn(
                "문맥 분류 run 거절: noteId={}, runKey={}, rejection={}, httpStatus={}, errorCode={}, reason={}",
                run.noteId,
                runKey,
                rejection.name,
                rejection.httpStatus,
                rejection.errorCode,
                reason?.name,
            )
        }
        return run.terminalReplayException()
    }

    private data class TerminalErrorResponse(
        val success: Boolean = false,
        val data: Any? = null,
        val error: TerminalErrorBody,
    )

    private data class TerminalErrorBody(val code: String, val message: String, val details: Any? = null)
}

enum class ContextTerminalRejection(
    val runStatus: ContextClassificationRunStatus,
    val httpStatus: Int,
    val errorCode: String,
    val message: String,
) {
    STALE(
        ContextClassificationRunStatus.REJECTED_STALE,
        409,
        "CONTEXT_SNAPSHOT_STALE",
        "분석 입력이 최신이 아닙니다.",
    ),
    INVALID(
        ContextClassificationRunStatus.REJECTED_INVALID,
        422,
        "CONTEXT_APPLY_INVALID",
        "적용할 수 없는 요청입니다.",
    ),
}
