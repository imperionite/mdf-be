package com.imperionite.mdfapi.auth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.ECDSAVerifier
import com.nimbusds.jose.jwk.ECKey
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jwt.SignedJWT
import kotlinx.serialization.json.jsonObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.UUID

class SupabaseTokenVerifier(
    private val supabaseUrl: String,
    private val anonKey: String,
    private val issuer: String,
    private val jwksUrl: String,
) {
    private val http = HttpClient.newBuilder().build()

    @Volatile private var cachedKeys: JWKSet? = null

    @Volatile private var keysFetchedAt: Instant = Instant.EPOCH

    suspend fun verify(token: String): AuthenticatedUser? = try {
        val jwt = SignedJWT.parse(token)
        when (jwt.header.algorithm.name) {
            "ES256" -> verifyEs256(jwt)
            // Supabase's previous HS256 key remains valid for unexpired tokens.
            // Validate those tokens remotely; never store the old signing secret here.
            "HS256" -> verifyLegacyHs256(token)
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    private fun verifyEs256(jwt: SignedJWT): AuthenticatedUser? {
        if (jwt.header.algorithm != JWSAlgorithm.ES256) return null
        val keyId = jwt.header.keyID ?: return null
        val key = loadJwks().keys.filterIsInstance<ECKey>().firstOrNull { it.keyID == keyId } ?: return null
        if (key.curve.name != "P-256") return null
        if (!jwt.verify(ECDSAVerifier(key.toECPublicKey()))) return null
        val claims = jwt.jwtClaimsSet
        if (claims.issuer != issuer) return null
        if ("authenticated" !in (claims.audience ?: emptyList())) return null
        if (claims.expirationTime == null || claims.expirationTime.toInstant().isBefore(Instant.now())) return null
        if (claims.notBeforeTime != null && claims.notBeforeTime.toInstant().isAfter(Instant.now())) return null
        val subject = claims.subject ?: return null
        return AuthenticatedUser(UUID.fromString(subject), claims.getStringClaim("email"))
    }

    private fun loadJwks(): JWKSet {
        if (cachedKeys != null && keysFetchedAt.plusSeconds(300).isAfter(Instant.now())) return cachedKeys!!
        synchronized(this) {
            if (cachedKeys != null && keysFetchedAt.plusSeconds(300).isAfter(Instant.now())) return cachedKeys!!
            val request = HttpRequest.newBuilder(URI.create(jwksUrl)).GET().build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            check(response.statusCode() == 200) { "Supabase JWKS request failed: ${response.statusCode()}" }
            return JWKSet.parse(response.body()).also {
                cachedKeys = it
                keysFetchedAt = Instant.now()
            }
        }
    }

    private suspend fun verifyLegacyHs256(token: String): AuthenticatedUser? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val request =
                HttpRequest
                    .newBuilder(URI.create("${supabaseUrl.trimEnd('/')}/auth/v1/user"))
                    .header("Authorization", "Bearer $token")
                    .header("apikey", anonKey)
                    .GET()
                    .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() != 200) return@withContext null
            val json =
                kotlinx.serialization.json.Json
                    .parseToJsonElement(response.body())
                    .jsonObject
            val id = json["id"]?.toString()?.trim('"') ?: return@withContext null
            val email = json["email"]?.toString()?.trim('"')
            AuthenticatedUser(UUID.fromString(id), email)
        }
}
