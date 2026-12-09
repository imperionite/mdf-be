@file:Suppress("DEPRECATION")

package com.imperionite.mdfapi.auth

import io.ktor.server.auth.Principal
import java.util.UUID

data class AuthenticatedUser(
    val id: UUID,
    val email: String? = null
) : Principal
