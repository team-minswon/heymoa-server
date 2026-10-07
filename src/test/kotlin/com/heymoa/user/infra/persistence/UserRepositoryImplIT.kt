package com.heymoa.user.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class UserRepositoryImplIT(private val userRepository: UserRepository, private val fixtures: Fixtures) :
    AbstractIntegrationTest() {
    // users.email 은 OAuth 값 그대로라 대소문자가 섞여 있다. 호출자는 소문자로 맞춰 찾는다
    @Test
    fun `대소문자가 섞여 저장된 이메일을 소문자로 찾는다`() {
        val stored = fixtures.user("홍길동", "Mixed.Case@Example.com")

        val found = userRepository.findByEmail("mixed.case@example.com")

        assertThat(found?.id).isEqualTo(stored.id)
    }

    // @EnableJpaAuditing 이 영속 모듈의 JpaConfig 에 있다(APP-989). 빠지면 기본값 EPOCH 가 그대로 저장된다
    @Test
    fun `저장하면 생성 시각과 수정 시각이 감사 기능으로 채워진다`() {
        val stored = fixtures.user("감사", "audit@example.com")

        val found = requireNotNull(userRepository.findByEmail("audit@example.com"))

        assertThat(found.id).isEqualTo(stored.id)
        assertThat(found.createdAt).isAfter(Instant.EPOCH)
        assertThat(found.updatedAt).isAfter(Instant.EPOCH)
    }
}
