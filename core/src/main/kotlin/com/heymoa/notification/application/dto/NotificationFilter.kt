package com.heymoa.notification.application.dto

/**
 * 알림 목록 필터(APP-1337). 서버가 **페이지를 자르기 전에** 거른다 — 받은 페이지를 화면이 거르면 「더 보기」 뒤쪽 항목이 조용히 빠진다.
 * [ACTION_REQUIRED] 는 알림 행이 아니라 대상의 현재 상태로 판정한다(대기 중이고 만료되지 않은 초대).
 */
enum class NotificationFilter { ALL, UNREAD, ACTION_REQUIRED }
