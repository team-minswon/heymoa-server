package com.heymoa.workspace.application

interface GuestLinkSpeakerPort {
    fun repointSpeakers(fromParticipantId: String, toParticipantId: String): Long
}
