package com.ticket.booker3d.server.auth

import java.util.concurrent.ConcurrentHashMap

/**
 * The users the server has seen, so a ticket can be sent to an email address. A user is recorded
 * the first time they make a signed-in request; only Google-verified emails are stored.
 */
interface UserDirectory {
    fun remember(user: AuthUser)
    fun uidForEmail(email: String): String?
}

class InMemoryUserDirectory : UserDirectory {
    private val byEmail = ConcurrentHashMap<String, String>()
    override fun remember(user: AuthUser) { user.email?.let { byEmail[it.lowercase()] = user.uid } }
    override fun uidForEmail(email: String) = byEmail[email.trim().lowercase()]
}
