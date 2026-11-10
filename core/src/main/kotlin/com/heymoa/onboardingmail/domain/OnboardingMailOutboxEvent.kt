package com.heymoa.onboardingmail.domain

enum class OnboardingMailOutboxEvent {
    /** 첫 가입 안내 메일 한 통(PRO-73). 봉투에는 사용자 id 와 접수 표식만 있고 소비자가 행·사용자·설정을 다시 읽고 보낸다. */
    FIRST_MEETING_GUIDE_REQUESTED,
}
