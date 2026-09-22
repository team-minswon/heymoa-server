package com.heymoa.support.concurrent

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * [held] 가 잠근 행 뒤에 [blocked] 를 줄 세우고, [held] 쪽이 커밋된 **뒤에야** [blocked] 가 끝나게 합니다.
 *
 * 「잠그기 전에 읽은 스냅샷으로 잠근 뒤를 판정한다」 류의 결함은 두 트랜잭션이 이 순서로 겹쳐야만
 * 보입니다. [blocked] 가 300ms 안에 끝나면 줄을 서지 않은 것이므로 검사 자체가 틀린 것입니다.
 *
 * [beforeCommit] 은 [blocked] 가 줄 선 것을 확인한 뒤, 같은 트랜잭션에서 커밋 직전에 돕니다.
 */
fun commitBehind(
    transactionManager: PlatformTransactionManager,
    held: () -> Unit,
    blocked: () -> Unit,
    beforeCommit: () -> Unit = {},
) {
    val pool = Executors.newSingleThreadExecutor()
    try {
        val future = TransactionTemplate(transactionManager).execute {
            held()
            val future = pool.submit(blocked)
            assertThatThrownBy { future.get(300, TimeUnit.MILLISECONDS) }
                .isInstanceOf(TimeoutException::class.java)
            beforeCommit()
            future
        }
        requireNotNull(future).get(10, TimeUnit.SECONDS)
    } finally {
        pool.shutdownNow()
    }
}
