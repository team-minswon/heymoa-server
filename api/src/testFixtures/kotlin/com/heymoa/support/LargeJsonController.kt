package com.heymoa.support

import com.heymoa.common.presentation.api.response.AppResponse
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class LargeJsonController {
    @GetMapping("/v1/test/large-json")
    fun largeJson(): ResponseEntity<AppResponse<List<Int>>> = ResponseEntity.ok(
        AppResponse.success(
            List(1_000_000) {
                it
            },
        ),
    )

    @PostMapping("/v1/test/echo", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun echo(@RequestBody body: Map<String, String>): ResponseEntity<AppResponse<Map<String, String>>> =
        ResponseEntity.ok(AppResponse.success(body))
}
