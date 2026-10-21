package com.heymoa.user.application

import com.heymoa.shared.domain.Language
import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeUserLanguageService(private val userRepository: UserRepository) {
    /** 계정의 화면 언어를 바꾼다(PRO-65). 같은 값을 다시 보내도 결과가 같다. */
    @Transactional
    operator fun invoke(userId: String, language: Language) {
        if (!userRepository.changeLanguage(userId, language)) throw UserNotFoundException()
    }
}
