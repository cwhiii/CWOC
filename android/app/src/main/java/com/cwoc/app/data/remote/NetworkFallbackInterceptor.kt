package com.cwoc.app.data.remote

import android.util.Log
import com.cwoc.app.data.sync.NetworkFallbackState
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * OkHttp Interceptor that provides automatic network fallback.
 *
 * Replaces the previous inline dynamicUrlInterceptor in NetworkModule.
 * Rewrites requests to the currently active URL (primary or fallback),
 * and on connection-level failures, retries the request on the fallback URL.
 *
 * Only "can't reach the server" failures trigger fallback (connection refused,
 * unknown host, connect timeout). HTTP error responses (4xx, 5xx) and read
 * timeouts are returned/thrown as-is since they mean the server IS reachable.
 * When both URLs fail, the thrown IOException carries both error messages.
 *
 * Validates: Requirements 2.1–2.7
 */
class NetworkFallbackInterceptor(
    private val fallbackState: NetworkFallbackState
) : Interceptor {

    companion object {
        private const val TAG = "CWOC_FALLBACK"
        private const val WS_SYNC_PATH = "/ws/sync"
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()

        // WebSocket connections choose their own URL (primary vs fallback) in
        // WebSocketClient. Rewriting them here silently sent "fallback" attempts to
        // the active LAN URL; the connection then opened and the app wrongly switched
        // to Tailscale mode ("Connected via Tailscale" while on LAN). Pass through.
        if (originalRequest.url.encodedPath == WS_SYNC_PATH) {
            Log.d(TAG, "WebSocket request — not rewritten: ${originalRequest.url.host}")
            return chain.proceed(originalRequest)
        }

        // Resolve the currently active URL (primary or fallback depending on state)
        val activeUrl = fallbackState.resolveActiveUrl()
        if (activeUrl == null) {
            Log.d(TAG, "No active URL configured, proceeding with original request")
            return chain.proceed(originalRequest)
        }

        // Rewrite the request URL to the active server
        val request = rewriteUrl(originalRequest, activeUrl)
        Log.d(TAG, "Attempting request to active URL: $activeUrl (path: ${originalRequest.url.encodedPath})")

        // Full syncs (since=0) can take the server a long time to build. Keep the 5s
        // connect timeout (that's the "can't reach it" check) but drop the read timeout
        // so a server that is still working is never cut off.
        val baseChain = if (isFullSyncRequest(originalRequest)) {
            Log.d(TAG, "Full sync request — read timeout disabled (connect timeout stays 5s)")
            chain.withReadTimeout(0, TimeUnit.MILLISECONDS)
        } else chain

        return try {
            // Use 5s connect timeout for the primary attempt
            val response = baseChain.withConnectTimeout(5, TimeUnit.SECONDS).proceed(request)
            Log.d(TAG, "Request succeeded on active URL: $activeUrl (status: ${response.code})")
            response
        } catch (e: Exception) {
            // Only retry on connection-level failures
            if (!isConnectionFailure(e)) {
                Log.d(TAG, "Non-connection failure, rethrowing: ${e.javaClass.simpleName} - ${e.message}")
                throw e
            }

            Log.w(TAG, "Connection failure on active URL ($activeUrl): ${e.javaClass.simpleName} - ${e.message}")

            // Pick the OTHER network. When already in fallback mode the active URL IS
            // the fallback, so the alternative is the primary — retrying the fallback
            // URL again (the old behavior) meant LAN was never tried.
            val wasFallback = fallbackState.isFallback.value
            val fallbackUrl = (if (wasFallback) fallbackState.primaryUrl else fallbackState.fallbackUrl)
                ?.takeIf { !fallbackState.isSameHost(it, activeUrl) }
            if (fallbackUrl == null) {
                Log.w(TAG, "No alternate URL available (inFallback=$wasFallback), rethrowing original exception")
                throw e
            }

            Log.d(TAG, "Retrying request on alternate URL: $fallbackUrl (inFallback=$wasFallback, path: ${originalRequest.url.encodedPath})")

            // Rewrite original request to fallback URL
            val fallbackRequest = rewriteUrl(originalRequest, fallbackUrl)

            try {
                // Use 5s connect timeout for the fallback attempt
                val response = baseChain.withConnectTimeout(5, TimeUnit.SECONDS).proceed(fallbackRequest)
                Log.d(TAG, "Fallback request succeeded on: $fallbackUrl (status: ${response.code})")

                // Alternate succeeded — move the app onto it
                if (wasFallback) {
                    fallbackState.switchToPrimary()
                    Log.i(TAG, "Primary reachable again — switched back to primary URL: $fallbackUrl")
                } else {
                    fallbackState.switchToFallback()
                    Log.i(TAG, "Switched to fallback URL: $fallbackUrl")
                }

                response
            } catch (fallbackEx: Exception) {
                // Both URLs failed — report BOTH errors so the user sees why the
                // primary failed, not just the fallback's error.
                Log.e(TAG, "Fallback also failed ($fallbackUrl): ${fallbackEx.javaClass.simpleName} - ${fallbackEx.message}")
                val primaryLabel = fallbackState.labelForUrl(activeUrl)
                val fallbackLabel = fallbackState.labelForUrl(fallbackUrl)
                val combined = java.io.IOException(
                    "$primaryLabel ($activeUrl) failed: ${e.message} | " +
                        "$fallbackLabel ($fallbackUrl) failed: ${fallbackEx.message}",
                    fallbackEx
                )
                combined.addSuppressed(e)
                throw combined
            }
        }
    }

    /**
     * Rewrites the request URL's scheme, host, and port to match the target URL.
     * Preserves the original path, query parameters, headers, method, and body.
     */
    private fun rewriteUrl(originalRequest: Request, targetUrl: String): Request {
        val parsedUrl = targetUrl.trimEnd('/').toHttpUrlOrNull() ?: return originalRequest
        val newUrl = originalRequest.url.newBuilder()
            .scheme(parsedUrl.scheme)
            .host(parsedUrl.host)
            .port(parsedUrl.port)
            .build()
        return originalRequest.newBuilder().url(newUrl).build()
    }

    /**
     * Determines if an exception represents a connection-level failure
     * (server unreachable) vs. other types of errors.
     *
     * Only these exceptions trigger fallback — HTTP errors (4xx, 5xx) do NOT.
     */
    private fun isConnectionFailure(e: Exception): Boolean {
        if (e is ConnectException || e is UnknownHostException) return true
        // OkHttp raises SocketTimeoutException for BOTH a connect timeout
        // ("failed to connect to ... after 5000ms") and a read timeout ("timeout" /
        // "Read timed out"). Only the connect timeout means the server is unreachable;
        // a read timeout means it answered the connection and is slow, so switching
        // networks would be wrong.
        if (e is SocketTimeoutException) {
            val msg = e.message?.lowercase() ?: return false
            return msg.contains("connect")
        }
        return false
    }

    /** True for a full sync pull (GET /api/sync/changes with since=0). */
    private fun isFullSyncRequest(request: Request): Boolean {
        return request.url.encodedPath == "/api/sync/changes" &&
            request.url.queryParameter("since") == "0"
    }
}
