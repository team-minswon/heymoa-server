package com.realillust.auth.presentation

import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/auth")
class AuthV1Controller {

    @PostMapping("/google")
    fun googleLogin() {}

    @PostMapping("/refresh")
    fun refresh() {}

    @PostMapping("/logout")
    fun logout() {}
}
