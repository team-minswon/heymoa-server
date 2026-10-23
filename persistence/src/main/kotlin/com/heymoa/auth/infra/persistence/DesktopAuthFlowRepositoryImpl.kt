package com.heymoa.auth.infra.persistence

import com.heymoa.auth.application.DesktopAuthFlowRepository
import com.heymoa.auth.domain.DesktopAuthFlow
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class DesktopAuthFlowRepositoryImpl(private val repository: DesktopAuthFlowJpaRepository) : DesktopAuthFlowRepository {
    override fun deleteExpired(now: java.time.Instant, batchSize: Int) = repository.deleteExpired(now, batchSize)

    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 읽어 오는 행이 `find…ForUpdate` 로 이미 잠겨 영속 컨텍스트에 있으면 그 인스턴스를 그대로 갱신한다.
     */
    override fun save(flow: DesktopAuthFlow): DesktopAuthFlow {
        val entity = flow.id
            ?.let { id -> requireNotNull(repository.findByIdOrNull(id)) { "데스크톱 인증 흐름이 없습니다: id=$id" } }
            ?.also { it.reflect(flow) }
            ?: DesktopAuthFlowEntity.from(flow)
        return repository.save(entity).toDomain()
    }

    override fun findByTicketHashForUpdate(hash: String) = repository.findByTicketHashForUpdate(hash)?.toDomain()
    override fun findByCodeHashForUpdate(hash: String) = repository.findByCodeHashForUpdate(hash)?.toDomain()
    override fun findByProviderStateHashForUpdate(hash: String) =
        repository.findByProviderStateHashForUpdate(hash)?.toDomain()

    override fun deleteByUserId(userId: String): Int = repository.deleteByUserId(userId)
}
