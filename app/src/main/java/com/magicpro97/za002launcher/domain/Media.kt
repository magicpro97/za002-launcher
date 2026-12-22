package com.magicpro97.za002launcher.domain

/** One active session, flattened for [pickSession] so the choice is testable without Android. */
internal class SessionInfo(
    val id: Int,
    val app: String,
    val title: String?,
    val playing: Boolean,
    val lastActive: Long,
)

/**
 * Which session the card narrates: a playing one first (so a paused Spotify does not shadow the
 * radio that is actually sounding), otherwise the one that last moved. Null when there is none.
 */
internal fun pickSession(sessions: List<SessionInfo>): SessionInfo? =
    sessions.firstOrNull { it.playing } ?: sessions.maxByOrNull { it.lastActive }
