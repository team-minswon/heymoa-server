package com.heymoa.support.fixture

import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.outbox.infra.persistence.OutboxEventJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 확인 코드가 아웃박스 행을 읽는 자리다(APP-948). 아웃박스 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지 않고
 * 영속 저장소의 엔티티를 모델로 옮겨 돌려준다 — 포트(`OutboxEventRepository`)에 없는 전체 조회·개수만 여기 있다.
 * `findById` 가 [Optional] 인 것은 옛 저장소와 같은 모양으로 읽히게 하려는 것이다.
 */
@Component
class OutboxEventStore(private val outboxEventJpaRepository: OutboxEventJpaRepository) {
    fun findAll(): List<OutboxEvent> = outboxEventJpaRepository.findAll().map { it.toDomain() }

    fun findById(id: Long): Optional<OutboxEvent> = outboxEventJpaRepository.findById(id).map { it.toDomain() }

    fun count(): Long = outboxEventJpaRepository.count()
}
