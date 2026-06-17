package com.realillust.member.presentation

import com.realillust.member.application.MemberService
import org.springframework.web.bind.annotation.RestController

@RestController
class MemberV1Controller(
    private val memberService: MemberService
)
