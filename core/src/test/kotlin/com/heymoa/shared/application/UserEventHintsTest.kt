package com.heymoa.shared.application

import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamProperties
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronization.STATUS_COMMITTED
import org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK
import org.springframework.transaction.support.TransactionSynchronizationManager

class UserEventHintsTest :
    DescribeSpec({
        val hint = UserEventHint.NotificationsChanged("0K9GVJT2C4Q2A")

        fun hints(enabled: Boolean = true): Pair<UserEventHints, MutableList<UserEventHint>> {
            val published = mutableListOf<UserEventHint>()
            val port = object : UserEventHintPort {
                override fun publish(hint: UserEventHint) {
                    published += hint
                }
            }
            return UserEventHints(port, UserEventStreamProperties(enabled = enabled)) to published
        }

        /** 트랜잭션 동기화를 열고 [block] 을 부른 뒤 커밋 또는 롤백으로 끝낸다. */
        fun inTransaction(commit: Boolean, block: () -> Unit) {
            TransactionSynchronizationManager.initSynchronization()
            try {
                block()
                val syncs = TransactionSynchronizationManager.getSynchronizations()
                if (commit) syncs.forEach(TransactionSynchronization::afterCommit)
                val status = if (commit) STATUS_COMMITTED else STATUS_ROLLED_BACK
                syncs.forEach { it.afterCompletion(status) }
            } finally {
                TransactionSynchronizationManager.clearSynchronization()
            }
        }

        it("트랜잭션 안에서 부르면 커밋 뒤에 낸다") {
            val (hints, published) = hints()
            inTransaction(commit = true) {
                hints.publishAfterCommit(hint)
                published.shouldBeEmpty()
            }
            published shouldContainExactly listOf(hint)
        }

        it("롤백되면 내지 않는다") {
            val (hints, published) = hints()
            inTransaction(commit = false) { hints.publishAfterCommit(hint) }
            published.shouldBeEmpty()
        }

        it("꺼져 있으면 동기화도 등록하지 않는다") {
            val (hints, published) = hints(enabled = false)
            inTransaction(commit = true) {
                hints.publishAfterCommit(hint)
                TransactionSynchronizationManager.getSynchronizations().size shouldBe 0
            }
            published.shouldBeEmpty()
        }
    })
