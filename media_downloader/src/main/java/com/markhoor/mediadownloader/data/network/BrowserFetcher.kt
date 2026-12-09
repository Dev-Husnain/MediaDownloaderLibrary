package com.markhoor.mediadownloader.data.network

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.WebView
import android.webkit.WebViewClient
import com.markhoor.mediadownloader.core.Constants.Browser
import com.markhoor.mediadownloader.core.Constants.Download
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject

/**
 * Asks for something from inside a real browser engine, for an api that will not answer anything
 * else.
 *
 * **Why this exists.** The third-party resolver's api sits behind a bot check that refuses
 * its `api` paths with `403` and a Cloudflare page - measured from a desktop and a phone,
 * with a browser's `User-Agent`, with the whole set of headers a browser sends
 * (`sec-ch-ua`, `Sec-Fetch-*`, language, encoding), with cookies taken from its own front page,
 * and with the cache-busting parameter its own script uses. Its ordinary pages are answered `200`
 * to all of the same. The check is not reading the request's headers, then: it is reading what
 * kind of client is making it, down to the shape of the TLS handshake, and no http client can
 * dress as a browser convincingly enough. A browser can, because it is one. The module already
 * ships one for the browsing screen, so the call is made from a page loaded in it.
 *
 * **What it does not do.** It runs no page's own javascript on the module's behalf and exposes no
 * `@JavascriptInterface`: a bridge on a third-party page is a method that page can call. The
 * request is started by script this module wrote, the answer is left on `window` under a name of
 * this module's choosing, and it is read back by asking for that value - so the page can lie
 * about the answer to a request we made, which is the same trust already placed in the service,
 * and it can do nothing else.
 *
 * A `WebView` belongs to the main thread, so every part of this hops there and the caller waits.
 * One is kept and reused - building one and loading a page costs far more than a request - and
 * [close] gives it up when the module is asked for memory back.
 */
internal class BrowserFetcher(
    private val context: Context,
    private val json: Json,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {

    /**
     * One call at a time. They would otherwise share the engine and the one name the answer is
     * left under, so two links parsed at once - a playlist resolving while somebody pastes a
     * link - would each read whichever answer landed last. Everything below runs on the main
     * thread, so the state needs no guard of its own beyond this.
     */
    private val oneAtATime = Mutex()

    private var webView: WebView? = null
    private var loadedOrigin: String? = null

    /**
     * Runs a `fetch` of [url] from a page of the same origin and hands back what it answered.
     *
     * [origin] is the page to stand on: a request made from it carries that site's cookies and
     * counts as same-origin, which is the whole point - the same call made from nowhere is the
     * one that gets refused.
     */
    suspend fun fetchFromPage(
        origin: String,
        url: String,
        method: String = "GET",
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Result<String> = oneAtATime.withLock {
        withContext(mainDispatcher) {
            runCatching {
                val view = viewOn(origin) ?: error("No WebView to ask with")
                view.evaluateJavascript(requestScript(url, method, body, headers), null)
                awaitAnswer(view) ?: error("The page did not answer within ${Browser.PAGE_CALL_TIMEOUT_MS}ms")
            }.onFailure { Log.w(Download.LOG_TAG, "Asking $url from a page failed", it) }
        }
    }

    /** Lets the engine go. Safe to call more than once, and the next call builds another. */
    suspend fun close() = oneAtATime.withLock {
        withContext(mainDispatcher) {
            webView?.destroy()
            webView = null
            loadedOrigin = null
        }
    }

    /** The engine, standing on [origin]; `null` when there is no WebView to be had on this device. */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun viewOn(origin: String): WebView? {
        val view = webView ?: runCatching { WebView(context) }.getOrNull()?.also { fresh ->
            // Scripts, because the request is one. Nothing else is turned on: this page is never
            // shown, never typed into and never asked to remember anything.
            fresh.settings.javaScriptEnabled = true
            fresh.settings.domStorageEnabled = true
            webView = fresh
        } ?: return null
        if (loadedOrigin != origin) {
            loadedOrigin = if (load(view, origin)) origin else null
        }
        return view.takeIf { loadedOrigin == origin }
    }

    private suspend fun load(view: WebView, origin: String): Boolean {
        val loaded = CompletableDeferred<Boolean>()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) = finish(true)
            override fun onReceivedError(view: WebView?, request: android.webkit.WebResourceRequest?, error: android.webkit.WebResourceError?) =
                finish(request?.isForMainFrame != true)

            private fun finish(ok: Boolean) {
                loaded.complete(ok)
            }
        }
        view.loadUrl(origin)
        return withTimeoutOrNull(Browser.PAGE_LOAD_TIMEOUT_MS) { loaded.await() } == true
    }

    /**
     * The request, as script. It leaves the answer on `window` rather than returning it, because
     * a `fetch` finishes long after the script that started it has returned, and
     * `evaluateJavascript` only ever hands back what the script itself evaluated to.
     */
    private fun requestScript(url: String, method: String, body: String?, headers: Map<String, String>): String {
        val options = JSONObject()
            .put("method", method)
            .put("headers", JSONObject(headers))
            .apply { body?.let { put("body", it) } }
        return """
            (function () {
              window.${Browser.PAGE_ANSWER} = null;
              fetch(${JSONObject.quote(url)}, $options)
                .then(function (r) { return r.text().then(function (t) {
                  window.${Browser.PAGE_ANSWER} = JSON.stringify({ status: r.status, body: t });
                }); })
                .catch(function (e) {
                  window.${Browser.PAGE_ANSWER} = JSON.stringify({ status: 0, body: '', error: String(e) });
                });
              return 'asked';
            })();
        """.trimIndent()
    }

    /** Asks the page for the answer until it has one, or until there is no more waiting to do. */
    private suspend fun awaitAnswer(view: WebView): String? = withTimeoutOrNull(Browser.PAGE_CALL_TIMEOUT_MS) {
        while (true) {
            val answer = valueOf(view, "window.${Browser.PAGE_ANSWER}")
            if (answer != null) return@withTimeoutOrNull bodyOf(answer)
            delay(Browser.PAGE_POLL_MS)
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /** What the page says [expression] is, as text; `null` while it is still `null` over there. */
    private suspend fun valueOf(view: WebView, expression: String): String? {
        val value = CompletableDeferred<String?>()
        view.evaluateJavascript(expression) { value.complete(it) }
        val raw = value.await()
        if (raw == null || raw == "null") return null
        // What comes back is the value as json - a string arrives quoted and escaped.
        return runCatching { json.parseToJsonElement(raw).jsonPrimitive.content }.getOrNull()
    }

    private fun bodyOf(answer: String): String {
        val read = JSONObject(answer)
        read.optString("error").takeIf { it.isNotBlank() }?.let { error("The page could not ask: $it") }
        val status = read.optInt("status")
        val body = read.optString("body")
        if (status !in 200..299) error("The api answered $status from a page too")
        return body
    }
}
