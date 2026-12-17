package com.puretube.app.data.adblock

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/**
 * Network-layer request filter for YouTube WebView.
 *
 * Blocks known Google/YouTube ad hosts and ad telemetry endpoints while explicitly
 * preserving Google authentication domains (`accounts.google.com`) and core YouTube assets.
 */
object AdBlockFilter {

    private val PROTECTED_AUTH_HOSTS = setOf(
        "accounts.google.com",
        "accounts.youtube.com",
        "myaccount.google.com",
        "oauth2.googleapis.com",
        "clients1.google.com",
        "clients2.google.com",
        "ssl.gstatic.com",
        "fonts.gstatic.com"
    )

    private val BLOCKED_AD_DOMAINS = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "ads.youtube.com",
        "2mdn.net"
    )

    private val BLOCKED_URL_FRAGMENTS = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/ptracking",
        "/get_midroll_info",
        "/youtubei/v1/player/ad_break"
    )

    /**
     * Returns true if [uri] targets an ad domain or ad endpoint and is safe to block.
     * Authentication and account sign-in endpoints are always allowed.
     */
    fun shouldBlock(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false

        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        if (isProtectedAuthHost(host)) return false

        if (BLOCKED_AD_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }) {
            return true
        }

        val pathAndQuery = buildString {
            append(uri.encodedPath?.lowercase().orEmpty())
            val query = uri.encodedQuery?.lowercase()
            if (!query.isNullOrEmpty()) {
                append('?')
                append(query)
            }
        }

        if (BLOCKED_URL_FRAGMENTS.any { fragment -> pathAndQuery.contains(fragment) }) {
            return true
        }

        // Block YouTube ad-only player/log queries while keeping standard video playback intact
        if (host.endsWith("youtube.com") && pathAndQuery.contains("adformat=")) {
            return true
        }

        return false
    }

    /**
     * Returns a fresh empty [WebResourceResponse] for each blocked network request.
     */
    fun emptyResponse(): WebResourceResponse {
        return WebResourceResponse(
            "text/plain",
            "utf-8",
            200,
            "OK",
            mapOf("Access-Control-Allow-Origin" to "*"),
            ByteArrayInputStream(ByteArray(0))
        )
    }

    private fun isProtectedAuthHost(host: String): Boolean {
        return PROTECTED_AUTH_HOSTS.any { authHost ->
            host == authHost || host.endsWith(".$authHost")
        } || host.startsWith("accounts.google.")
    }
}
