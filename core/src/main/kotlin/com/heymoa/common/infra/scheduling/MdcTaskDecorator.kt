package com.heymoa.common.infra.scheduling

import org.slf4j.MDC
import org.springframework.core.task.TaskDecorator

/**
 * 제출 시점의 MDC 를 작업 스레드에 복사하고 끝나면 되돌린다. 안 하면 배경 작업의 로그에 requestId 가
 * 안 붙어, 계기를 만든 요청과 그 뒤의 실패를 이을 수 없다.
 */
class MdcTaskDecorator : TaskDecorator {
    override fun decorate(task: Runnable): Runnable {
        val submitted = MDC.getCopyOfContextMap()
        return Runnable {
            val previous = MDC.getCopyOfContextMap()
            if (submitted != null) MDC.setContextMap(submitted) else MDC.clear()
            try {
                task.run()
            } finally {
                if (previous != null) MDC.setContextMap(previous) else MDC.clear()
            }
        }
    }
}
