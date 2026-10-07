package com.heymoa.support.fixture

import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 사용자를 저장하고 읽는 자리다(APP-997). 사용자 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지
 * 않고 포트([UserRepository])를 거친다 — 포트에 없는 개수·전체 조회·flush 만 영속 저장소를 쓴다.
 *
 * **`save`·`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 */
@Component
class UserStore(private val userRepository: UserRepository, private val userJpaRepository: UserJpaRepository) {
    fun save(user: User): User = userRepository.save(user)

    fun saveAndFlush(user: User): User = userRepository.save(user).also { userJpaRepository.flush() }

    fun findById(id: String): Optional<User> = Optional.ofNullable(userRepository.findById(id))

    fun findAll(): List<User> = userJpaRepository.findAll().map { it.toDomain() }

    fun deleteById(id: String) = userJpaRepository.deleteById(id)

    fun count(): Long = userJpaRepository.count()
}
