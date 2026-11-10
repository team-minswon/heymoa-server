package com.heymoa.onboardingmail.presentation.scheduler

import com.heymoa.onboardingmail.application.DispatchOnboardingMailsService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 첫 가입 안내 메일 예약·접수를 주기 실행한다. 켜짐은 서비스가 틱마다 설정으로 판단한다. 보내는 것은 큐 소비자다. */
@Component
class OnboardingMailScheduler(private val dispatch: DispatchOnboardingMailsService) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 틱 이어지면 유형이 바뀔 때만 적는다. 다음 틱에 다시 읽으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${onboarding-mail.interval:PT1M}")
    fun run() {
        runCatching { dispatch() }
            .onSuccess {
                lastFailure = null
                if (it > 0) log.info("첫 가입 안내 메일 접수 완료: count={}", it)
            }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("첫 가입 안내 메일 틱 실패: exception={}", type)
                lastFailure = type
            }
    }
}
