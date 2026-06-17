package com.realillust.check.presentation

import com.realillust.check.application.CheckService
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/checks")
class CheckV1Controller(
    private val checkService: CheckService
) {

    @PostMapping("/sync")
    fun checkSync() {

    }

    @PostMapping("/async")
    fun checkAsync() {

    }
}
