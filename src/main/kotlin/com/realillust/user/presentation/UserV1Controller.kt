package com.realillust.user.presentation

import com.realillust.user.application.UserService
import org.springframework.web.bind.annotation.RestController

@RestController
class UserV1Controller(
    private val userService: UserService
)
