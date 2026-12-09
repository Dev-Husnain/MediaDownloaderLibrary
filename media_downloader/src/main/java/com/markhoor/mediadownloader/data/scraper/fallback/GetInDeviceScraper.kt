package com.markhoor.mediadownloader.data.scraper.fallback

import com.markhoor.mediadownloader.core.Constants.GetInDevice
import com.markhoor.mediadownloader.core.Constants.Network
import com.markhoor.mediadownloader.core.Constants.QualityLabels
import com.markhoor.mediadownloader.core.array
import com.markhoor.mediadownloader.core.text
import com.markhoor.mediadownloader.data.network.BrowserFetcher
import com.markhoor.mediadownloader.data.network.HttpFetcher
import com.markhoor.mediadownloader.data.scraper.MediaGoneException
import com.markhoor.mediadownloader.data.scraper.ScrapedMediaDto
import com.markhoor.mediadownloader.data.scraper.ScrapedQualityDto
import com.markhoor.mediadownloader.data.scraper.SiteScraper
import com.markhoor.mediadownloader.domain.models.MediaType
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/**
 * A third-party resolver raced alongside several sites' own scrapers as a fallback. It reads a
 * post as someone who is signed in to it, which is its whole worth: Instagram shows a signed-out
 * request no media at all, and this answers for it anyway.
 *
 * **Two requests, in order:** the api refuses a link with `401 {"error":"Missing request token"}`
 * unless the request carries a token from [GetInDevice.TOKEN_URL], so the token is asked for first
 * and a failed token means no answer rather than a wasted second request. A token is good for more
 * than one link but carries the moment it was issued, so it is asked for each time rather than
 * kept - two cheap requests on a path that only runs when a site's own reader came back empty.
 *
 * The api is read defensively on purpose: it is somebody else's private api with no documentation
 * and no promises, and it has already been rebuilt under this module once (the `/wp-json/aio-dl/`
 * route it used to answer on is gone, and a call to it looked exactly like a link with no media
 * behind it). Every field is read as text whether it arrives as a string, a number or `null`, so a
 * shape that changes again costs this reader its answer and nothing else.
 */
private val TOKEN_IN_TEXT = Regex(""""token"\s*:\s*"([A-Za-z0-9][A-Za-z0-9._-]{15,})"""")

internal class GetInDeviceScraper(
    private val fetcher: HttpFetcher,
    /**
     * A real browser engine, for when the api refuses an http client. `null` leaves the scraper
     * exactly as it was: every call is an ordinary request, and a refusal is the end of it.
     */
    private val browser: BrowserFetcher? = null,
) : SiteScraper() {

    private val headers = mapOf(
        "Origin" to GetInDevice.ORIGIN,
        Network.HEADER_REFERER to "${GetInDevice.ORIGIN}/",
        "Accept" to Network.ACCEPT_JSON,
        // Without it the bot check in front of the api answers a challenge page, which lands here
        // as a json error and costs the fallback every link. See [GetInDevice.USER_AGENT].
        Network.HEADER_USER_AGENT to GetInDevice.USER_AGENT,
    )

    /**
     * Asking for the front page the way a browser asks for a page, which is what it takes to be
     * given one with a token in it. Measured: the same address asked for with
     * `Accept: application/json` is answered `200` and 39,219 bytes with no token anywhere in it,
     * and asked for as html is answered 39,979 bytes with the token in the markup. The site
     * renders for whoever is asking, so asking as an api client gets a page built for one.
     *
     * No `Origin` or `Referer` either: a browser opening a front page sends neither, and this
     * request is a page being opened rather than a call from one.
     */
    private val pageHeaders = mapOf(
        "Accept" to Network.ACCEPT_HTML,
        "Accept-Language" to Network.ACCEPT_LANGUAGE,
        Network.HEADER_USER_AGENT to GetInDevice.USER_AGENT,
    )

    override suspend fun scrapeOrNull(url: String): ScrapedMediaDto? {
        // Said as a failure, not as nothing found: no token means the api could not be read at
        // all, which is the service being down or changed - not this link having no media behind
        // it. Only the first is worth telling anyone about, and they are the same silence here.
        val token = tokenOrNull() ?: error("No token from ${GetInDevice.TOKEN_URL}; the api could not be read")
        val answer = askTheApi(url, token)
        val media = fetcher.json.parseToJsonElement(answer)
        media.text("error")?.let { refusal ->
            // Said as a failure rather than returned as nothing: it is the one refusal that tells
            // a caller a session would not have helped. See [GetInDevice.GONE_WORDS].
            val said = refusal.lowercase(Locale.US)
            if (GetInDevice.GONE_WORDS.any { said.contains(it) }) throw MediaGoneException(refusal)
            return null
        }
        if (readTheSiteItself(media.text("title"), media.text("source"))) return null

        val pictures = pictures(media)
        val videos = videos(media)
        return ScrapedMediaDto(
            // Sound alone only where there is nothing to watch or look at: on a reel the api lists
            // the same progressive file again as its audio, which is not a second quality.
            qualities = (videos + pictures).ifEmpty { sounds(media) },
            title = media.text("title"),
            thumbnailUrl = media.text("thumbnail"),
            durationMillis = media.text("duration")?.toDoubleOrNull()?.times(1_000)?.toLong(),
        )
    }

    /**
     * The api's answer about [url], asked for in the ordinary way and then, if that is not json,
     * from inside a page of the site.
     *
     * **Both, in that order.** An ordinary request is a few hundred bytes and no engine; a page
     * is a browser started up and a site loaded, which is worth it only when there is no other
     * way. Today there is no other way - the api answers an http client `403` and a Cloudflare
     * page, whatever headers it carries - but that is this month's arrangement rather than a law,
     * and the cheap way is tried first so the day it works again costs nothing to notice.
     */
    private suspend fun askTheApi(url: String, token: String): String {
        val body = buildJsonObject { put("url", url) }.toString()
        val asked = headers + (GetInDevice.TOKEN_HEADER to token)
        val direct = fetcher.postJson(GetInDevice.API_URL, body, asked).getOrNull()
        if (direct != null && direct.looksLikeJson()) return direct
        val fromPage = browser?.fetchFromPage(
            origin = GetInDevice.TOKEN_PAGE_URL,
            url = GetInDevice.API_URL,
            method = "POST",
            body = body,
            headers = asked + ("Content-Type" to Network.ACCEPT_JSON),
        )?.getOrNull()
        // Not `direct`: it is the refusal page, and returning it only moves the failure to the
        // json parser, where it reads as the api having changed shape rather than refused.
        return fromPage ?: error("The api refused a request and a page alike")
    }

    /** Json, or a page served in its place. The api answers one when it is well and one when not. */
    private fun String.looksLikeJson(): Boolean = trimStart().firstOrNull() in setOf('{', '[')

    /**
     * A token, from the api if it will give one and from the front page if it will not.
     *
     * **Both, because the api answers both ways.** `/api/token/` is meant to answer
     * `{"token":"..."}`, and behind its bot check it answers a Cloudflare page instead - measured
     * `403` from a phone and from a desktop, with a browser's name, with every header a browser
     * sends and with the cache-busting parameter the site's own script uses. The front page is
     * answered `200` and is served with a token in it, so a json answer is read as json, anything
     * else is looked through for the token as text, and only when neither has one is there none.
     *
     * In that order by what each is worth, not by what it costs. The api's own token carries the
     * moment it was issued - `9bd1266...dc76.1796802058050` - and is the one the api honours. The
     * front page's is 32 hex characters and **the same every time**: byte for byte identical a
     * week apart and from two machines, so it is baked into the page rather than minted for a
     * caller, and the api refused a call carrying it. It is tried last because something is
     * better than nothing on the day the other two are gone, not because it is expected to work.
     */
    private suspend fun tokenOrNull(): String? =
        tokenFromApiOrNull() ?: tokenFromApiInAPageOrNull() ?: tokenFromPageOrNull()

    /** The api's own token, asked for from inside a page of the site - the only one it honours. */
    private suspend fun tokenFromApiInAPageOrNull(): String? = browser
        ?.fetchFromPage(GetInDevice.TOKEN_PAGE_URL, GetInDevice.TOKEN_URL)
        ?.getOrNull()
        ?.let(::tokenIn)

    private suspend fun tokenFromApiOrNull(): String? {
        val answer = fetcher.getText(GetInDevice.TOKEN_URL, headers).getOrNull() ?: return null
        // Its own shape first; a page served in its place is still worth reading for the token.
        return runCatching { fetcher.json.parseToJsonElement(answer).text("token") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: tokenIn(answer)
    }

    private suspend fun tokenFromPageOrNull(): String? =
        fetcher.getText(GetInDevice.TOKEN_PAGE_URL, pageHeaders).getOrNull()?.let(::tokenIn)

    /**
     * Whether the answer is the site's own page rather than a post. A link Facebook does not have
     * is answered with the Watch feed, and one Threads does not have with its sign-up page, so the
     * service reads whatever media that page carries and offers it as the link's - a real,
     * playable video belonging to somebody else entirely. The only thing that gives it away is
     * that the page's title is the site's own name or its sign-up line, so that is what is
     * refused. See [GetInDevice.SHELL_NAMES].
     *
     * Best effort, deliberately: it is one string, and a site that writes it in another language
     * gets past. A post of one's own titled nothing but `Facebook` is refused with it, which is
     * the side to err on - the site's own reader is racing this one and answers such a post too.
     */
    private fun readTheSiteItself(title: String?, source: String?): Boolean {
        val named = title?.trim()?.lowercase(Locale.US)?.ifEmpty { null } ?: return false
        if (named in GetInDevice.SHELL_NAMES) return true
        if (GetInDevice.SHELL_OPENINGS.any { named.startsWith(it) }) return true
        // `LinkedIn Login, Sign in`: the site's name and then what the page is for.
        val site = source?.trim()?.lowercase(Locale.US)?.ifEmpty { null } ?: return false
        return named.startsWith(site) && GetInDevice.SHELL_WORDS.any { named.contains(it) }
    }

    private fun videos(media: JsonElement): List<ScrapedQualityDto> =
        media.array("videos").orEmpty().mapNotNull { entry ->
            val stream = entry.text("hlsStreamUrl")?.takeIf { entry.text("is_hls").toBoolean() }
            val url = stream ?: entry.text("url") ?: return@mapNotNull null
            ScrapedQualityDto(
                url = url,
                type = MediaType.Video,
                label = labelOf(entry.text("quality")),
                sizeBytes = entry.text("size")?.toLongOrNull(),
                // The api says when a video's sound is a file of its own; ours joins the two.
                audioUrl = if (entry.names("mergeParts")) soundApartFrom(media, url) else null,
            )
        }

    /**
     * The pictures the post itself holds. An account's own picture is dropped first: the service
     * answers a reel it cannot resolve with that instead of an error, and nothing else in the
     * answer says so. See [GetInDevice.PROFILE_PICTURE_PATH]. With it gone there is no quality
     * left, which `SiteScraper.scrape` reads as the nothing it is.
     */
    private fun pictures(media: JsonElement): List<ScrapedQualityDto> {
        val photos = media.array("photos").orEmpty().filterNot { entry ->
            entry.text("url")?.let { GetInDevice.PROFILE_PICTURE_PATH.containsMatchIn(it) } == true
        }
        return photos.mapIndexedNotNull { index, entry ->
            val url = entry.text("url") ?: return@mapIndexedNotNull null
            ScrapedQualityDto(
                url = url,
                type = MediaType.Image,
                // One picture is the media; several are an album, where which one it is matters.
                label = if (photos.size > 1) "${QualityLabels.MEDIA}_${index + 1}" else QualityLabels.IMAGE,
                sizeBytes = entry.text("size")?.toLongOrNull(),
            )
        }
    }

    private fun sounds(media: JsonElement): List<ScrapedQualityDto> =
        media.array("audios").orEmpty().mapNotNull { entry ->
            val url = entry.text("url") ?: return@mapNotNull null
            ScrapedQualityDto(url, MediaType.Audio, label = QualityLabels.MEDIA, sizeBytes = entry.text("size")?.toLongOrNull())
        }

    /** The first sound that is not the file it would be joined to; the api repeats a url freely. */
    private fun soundApartFrom(media: JsonElement, videoUrl: String): String? =
        media.array("audios").orEmpty().firstNotNullOfOrNull { entry ->
            entry.text("url")?.takeIf { it != videoUrl }
        }

    /**
     * The token written into whatever was served: `"token":"94dd383d69b6..."`, quoted as json
     * inside the page's own markup.
     *
     * Long, and dots and dashes allowed in it, because the two places it comes from do not write
     * it the same way: the front page carries 32 hex characters and the api answers
     * `9bd1266...dc76.1796802058050`, a token with the moment it was issued stuck on the end. A
     * pattern that allowed only letters and digits read the front page's and silently missed the
     * api's, which is the one worth having.
     */
    private fun tokenIn(text: String): String? =
        TOKEN_IN_TEXT.find(text)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    /** Whether the api said anything at all under [key] - a list, a word, anything but null. */
    private fun JsonElement.names(key: String): Boolean =
        (this as? JsonObject)?.get(key)?.let { it !is JsonNull } == true

    /**
     * What to call a quality. The api labels a video with its frame size (`1080x1920`), which is
     * the long side on a reel and the short side on anything landscape; a person reads the short
     * one as the quality, so `1080x1920` and `1920x1080` are both `1080p`. Anything else it says
     * (`HD`, `audio`) is left as it is.
     */
    private fun labelOf(quality: String?): String {
        val sides = quality?.split('x')?.mapNotNull(String::toIntOrNull)?.takeIf { it.size == 2 }
        return sides?.min()?.let { "${it}p" } ?: quality?.takeIf { it.isNotBlank() } ?: QualityLabels.HD
    }
}
