package com.heymoa.auth.presentation.scheduler

import com.heymoa.auth.application.CleanupDesktopAuthService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class DesktopAuthCleanupScheduler(private val cleanupService: CleanupDesktopAuthService) {
    @Scheduled(fixedDelayString = "\${auth.desktop.cleanup-delay:PT1M}")
    fun cleanup() {
        runCatching { cleanupService() }
            .onFailure { if (it is Error) throw it }
    }
}
