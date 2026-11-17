package com.heymoa.common.infra.scheduling

import org.slf4j.MDC
import org.springframework.core.task.TaskDecorator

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
