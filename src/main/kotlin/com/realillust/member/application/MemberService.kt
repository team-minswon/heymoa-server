package com.realillust.member.application

import org.springframework.stereotype.Service

@Service
class MemberService(
    private val memberRepository: MemberRepository,
    private val memberDao: MemberDao
) {
}
