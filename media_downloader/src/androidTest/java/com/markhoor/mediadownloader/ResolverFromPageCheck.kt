package com.markhoor.mediadownloader

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.markhoor.mediadownloader.core.Constants.Download
import com.markhoor.mediadownloader.core.Constants.GetInDevice
import com.markhoor.mediadownloader.core.Constants.Network
import com.markhoor.mediadownloader.data.network.BrowserFetcher
import com.markhoor.mediadownloader.data.network.HttpClientFactory
import com.markhoor.mediadownloader.data.network.HttpFetcher
import com.markhoor.mediadownloader.data.scraper.NoMediaException
import com.markhoor.mediadownloader.data.scraper.fallback.GetInDeviceScraper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Whether the third-party resolver's api, which refuses every http client with a Cloudflare page,
 * answers a call made from inside a page in a real browser engine.
 *
 * This is the whole premise of `BrowserFetcher`, and it cannot be checked anywhere but on a
 * device: it needs a `WebView`, and it needs the live service, whose refusal is the thing being
 * worked around. It is also the part most likely to stop being true - the check exists so that
 * can be found out by running it rather than by a user reporting it.
 *
 * Needs a connection. Says what it got either way, under `MediaDownloader`.
 */
@RunWith(AndroidJUnit4::class)
class ResolverFromPageCheck {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val reel = InstrumentationRegistry.getArguments().getString("reel")
        ?: "https://www.instagram.com/reels/Df9cSf-uuG3/"

    /**
     * A link per site the resolver is a backup for, so what is proven is the engine and not one
     * host. Pass `-Pandroid.testInstrumentationRunnerArguments.tiktok=<url>` and so on to use
     * your own; a link that has since been taken down fails the media assertion, not the engine
     * one, which is why the two are apart.
     */
    private val others: List<Pair<String, String>> = listOf(
        "tiktok" to "https://www.tiktok.com/@2brother4100/video/7682479112115588360",
        "pinterest" to "https://www.pinterest.com/pin/62628251062820323/",
    ).map { (site, fallback) ->
        site to (InstrumentationRegistry.getArguments().getString(site) ?: fallback)
    }

    @Test
    fun theApiAnswersACallMadeFromInsideItsOwnPage() = runBlocking {
        val browser = BrowserFetcher(context, HttpClientFactory.json)
        try {
            val token = browser.fetchFromPage(GetInDevice.TOKEN_PAGE_URL, GetInDevice.TOKEN_URL)
            Log.d(Download.LOG_TAG, "token from a page: ${token.getOrNull()?.take(120) ?: token.exceptionOrNull()}")

            val said = token.getOrNull()?.let { Regex(""""token"\s*:\s*"([A-Za-z0-9][A-Za-z0-9._-]{15,})"""").find(it)?.groupValues?.get(1) }
            assertTrue("the token call was refused from a page too", said != null)

            val answer = browser.fetchFromPage(
                origin = GetInDevice.TOKEN_PAGE_URL,
                url = GetInDevice.API_URL,
                method = "POST",
                body = """{"url":"$reel"}""",
                headers = mapOf(
                    "Content-Type" to Network.ACCEPT_JSON,
                    GetInDevice.TOKEN_HEADER to said.orEmpty(),
                ),
            )
            val body = answer.getOrNull()
            Log.d(Download.LOG_TAG, "api from a page: ${body?.take(400) ?: answer.exceptionOrNull()}")

            assertTrue("the api was refused from a page too: ${answer.exceptionOrNull()}", body != null)
            assertTrue("it answered something that is not json: ${body?.take(120)}", body!!.trimStart().startsWith("{"))
            assertTrue("it answered json with no media in it: ${body.take(300)}", body.contains("\"url\""))
        } finally {
            browser.close()
        }
    }

    /**
     * The scraper itself, with the engine behind it: the token, the call, and the json turned
     * into media. One level above the call - the answer has to be the shape the module reads,
     * not merely json, and the scraper has to reach for the engine on its own when the ordinary
     * request is refused.
     */
    @Test
    fun theScraperReadsTheReelThroughTheEngineWhenTheApiRefusesARequest() = runBlocking {
        val browser = BrowserFetcher(context, HttpClientFactory.json)
        try {
            val scraper = GetInDeviceScraper(
                fetcher = HttpFetcher(HttpClientFactory.create(), HttpClientFactory.json),
                browser = browser,
            )

            val media = scraper.scrape(reel).getOrThrow()
            Log.d(Download.LOG_TAG, "scraped through the engine: ${media.title} / ${media.qualities.size} qualities")

            assertTrue("it read no media", media.qualities.isNotEmpty())
            assertTrue("every quality needs somewhere to download from", media.qualities.all { it.url.startsWith("http") })
        } finally {
            browser.close()
        }
    }

    /**
     * The same engine, for every other site the resolver backs up. Nothing in the call is per
     * site - the refusal is Cloudflare's, on the api, and the link is only a value in the body -
     * so one engine either serves them all or none, and this is what says which. The sites that
     * have their own reader use the backup only when it comes back empty; here it is asked
     * directly, which is the harder case.
     */
    @Test
    fun theEngineServesEverySiteTheResolverBacksUp() = runBlocking {
        val browser = BrowserFetcher(context, HttpClientFactory.json)
        try {
            val scraper = GetInDeviceScraper(
                fetcher = HttpFetcher(HttpClientFactory.create(), HttpClientFactory.json),
                browser = browser,
            )

            val read = others.map { (site, url) ->
                val media = scraper.scrape(url)
                Log.d(
                    Download.LOG_TAG,
                    "$site through the engine: " + media.fold(
                        onSuccess = { "${it.title} / ${it.qualities.size} qualities" },
                        onFailure = { "nothing: $it" },
                    ),
                )
                Triple(site, url, media)
            }

            /*
             * Two failures, and only one of them is this check's business. `NoMediaException` is
             * the resolver answering that it read nothing - a link taken down since, or a site it
             * no longer reads - and says nothing about the engine. Anything else is the call not
             * getting through, which is the whole point here, so they are asserted apart rather
             * than as one.
             */
            val (readNothing, refused) = read
                .filter { it.third.isFailure }
                .partition { it.third.exceptionOrNull() is NoMediaException }
            assertTrue(
                "the engine did not get through for ${refused.map { it.first }}: " +
                    refused.firstOrNull()?.third?.exceptionOrNull(),
                refused.isEmpty(),
            )
            assertTrue(
                "the resolver read nothing at ${readNothing.map { it.second }} - a dead link, or " +
                    "a site it stopped reading; pass another with -Pandroid." +
                    "testInstrumentationRunnerArguments.<site>=<url>",
                readNothing.isEmpty(),
            )
        } finally {
            browser.close()
        }
    }
}
