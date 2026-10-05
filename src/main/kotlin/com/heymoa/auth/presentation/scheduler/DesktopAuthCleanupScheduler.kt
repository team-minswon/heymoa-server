package com.heymoa.auth.presentation.scheduler

import com.heymoa.auth.application.DesktopAuthHandler
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class DesktopAuthCleanupScheduler(private val handler: DesktopAuthHandler) {
    @Scheduled(fixedDelayString = "\${auth.desktop.cleanup-delay:PT1M}")
    fun cleanup() {
        handler.deleteExpired()
    }
}
