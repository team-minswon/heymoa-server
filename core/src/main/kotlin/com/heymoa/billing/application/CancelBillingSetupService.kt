package com.heymoa.billing.application

import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.SetupStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 원 등록자가 시작 전(CREATED·AUTHORIZED) 등록을 닫아 진행 슬롯을 비운다. 이미 닫힌 등록은 그대로 돌려주고(멱등), 발급을 시작한
 * 등록은 닫지 않는다(409 — 결과는 복구가 확정한다).
 */
@Service
class CancelBillingSetupService(
    private val commandHandler: BillingCommandHandler,
    private val setups: SetupRepository,
    private val view: BillingSetupViewHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CancelBillingSetupCommand): BillingSetupStatusResult {
        commandHandler.lockAsAdmin(command.workspaceId, command.userId)
        val root = commandHandler.lockRoot(command.workspaceId) ?: throw BillingSetupNotFoundException()
        val setup = setups.findByIdForUpdate(command.setupId)
            ?.takeIf { it.subscriptionId == root.id && it.actorUserId == command.userId }
            ?: throw BillingSetupNotFoundException()
        when {
            setup.status.closableBeforeStart -> {
                setups.save(setup.apply { cancel(USER_CANCELED) })
                log.info("결제 카드 등록 취소 완료: setupId={}, userId={}, reason={}", setup.id, command.userId, USER_CANCELED)
            }

            setup.status == SetupStatus.CANCELED || setup.status == SetupStatus.EXPIRED -> Unit

            else -> throw BillingStateChangedException()
        }
        return view.statusOf(setup, command.workspaceId, accessLost = false)
    }

    companion object {
        const val USER_CANCELED = "USER_CANCELED"
    }
}
