package com.heymoa.support.valkey

import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import org.springframework.beans.factory.getBean
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.test.context.junit.jupiter.SpringExtension

/**
 * 턴 스트림과 취소 키를 비운다. `PostgresDataCleaner`·`MockServerResetExtension` 과 같은 규율이다 —
 * [ValkeyContainerInitializer] 가 컨테이너를 JVM 에 한 벌만 띄우므로 공유 상태다.
 *
 * **지금 안 부딪히는 것은 격리가 아니라 우연이다.** 키가 `heymoa:turn:{turnId}` 이고 turnId 가
 * 전부 TSID 나 `TestTsid.of(UUID.randomUUID())` 라 매번 다를 뿐이다. `TestTsid.of("turn")` 처럼
 * **이름에서 결정적으로 뽑은 id** 를 키로 쓰는 순간 앞 검사가 남긴 프레임을 그대로 읽는다.
 * Postgres·MockWebServer 였다면 확장이 막아 줬을 자리다.
 *
 * 운영이 거는 TTL(600초)은 여기서 도움이 안 된다. 스위트 전체가 그 안에 끝난다.
 */
class ValkeyDataCleanupExtension : BeforeEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        SpringExtension.getApplicationContext(context)
            .getBean<StringRedisTemplate>()
            .execute { connection -> connection.serverCommands().flushDb() }
    }
}
