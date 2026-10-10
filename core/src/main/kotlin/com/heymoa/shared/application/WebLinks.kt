package com.heymoa.shared.application

/** 메일에 싣는 웹 화면 주소입니다. 웹 라우트가 바뀌면 여기 한 곳을 고칩니다. */
object WebLinks {
    fun note(baseUrl: String, workspaceId: String, noteId: String): String = "$baseUrl/w/$workspaceId/notes/$noteId"

    fun invite(baseUrl: String, token: String): String = "$baseUrl/invite?token=$token"
}
