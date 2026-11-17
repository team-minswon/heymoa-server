package com.heymoa.user.application

import com.heymoa.shared.domain.Language
import com.heymoa.user.application.exception.UserNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ChangeUserLanguageService(private val userRepository: UserRepository) {
    @Transactional
    operator fun invoke(userId: String, language: Language) {
        if (!userRepository.changeLanguage(userId, language)) throw UserNotFoundException()
    }
}
