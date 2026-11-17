package com.heymoa.agentchat.domain

object ScopeMarkers {
    private val MARKER = Regex("""@\[((?:[^\]\\]|\\.)*)\]\((?:noteId|projectId):[0-9A-HJKMNP-TV-Z]{13}\)""")

    fun strip(content: String): String = MARKER.replace(content, " ")
}
