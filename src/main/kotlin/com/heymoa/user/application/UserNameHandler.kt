package com.heymoa.user.application

import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Component

/** 표시 이름 조회. 여러 유스케이스가 공유하므로 Service가 UserRepository를 직접 잡지 않도록 한 겹 둔다. */
@Component
class UserNameHandler(private val userRepository: UserRepository) {
    fun requireName(userId: String): String = userRepository.findById(userId)?.name ?: throw UserNotFoundException()

    /** 존재하지 않으면 null. 표시용 부가 정보라 없어도 요청이 실패하지 않는 경로에서 쓴다. */
    fun findName(userId: String): String? = userRepository.findById(userId)?.name
}
