package com.heymoa.onboardingmail.presentation.scheduler

import com.heymoa.onboardingmail.application.DispatchOnboardingMailsService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class OnboardingMailScheduler(private val dispatch: DispatchOnboardingMailsService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${onboarding-mail.interval:PT1M}")
    fun run() {
        runCatching { dispatch() }
            .onSuccess {
                lastFailure = null
                if (it > 0) log.info("첫 가입 안내 메일 접수 완료: count={}", it)
            }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("첫 가입 안내 메일 틱 실패: exception={}", type)
                lastFailure = type
            }
    }
}
