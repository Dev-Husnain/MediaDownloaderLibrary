# media_downloader — Host Guide

How to use the `media_downloader` module from an app ("the host"): setup, every public class,
function and model, and ready-to-copy recipes.

For how the module works inside, and why, see [`MODULE-GUIDE.md`](MODULE-GUIDE.md). This guide
covers only what a host can see and use.

---

## Contents

1. [What the module gives you](#1-what-the-module-gives-you)
2. [Adding it to a project](#2-adding-it-to-a-project)
3. [Initializing](#3-initializing)
4. [`MediaDownloader` — the entry point](#4-mediadownloader--the-entry-point)
5. [Models](#5-models)
6. [Errors](#6-errors)
7. [ViewModels for screens](#7-viewmodels-for-screens)
8. [Recipes](#8-recipes)
9. [Behaviour the host should know](#9-behaviour-the-host-should-know)
10. [Customizing](#10-customizing)
11. [Troubleshooting](#11-troubleshooting)
12. [Public API at a glance](#12-public-api-at-a-glance)

---

## 1. What the module gives you

| Area | What the module does | What stays with the host |
|---|---|---|
| **Link parsing** | Turns a pasted or shared link into media: title, thumbnail, every quality with a label and size | The screen that shows it |
| **Browser detection** | Finds media on the pages a WebView shows: page scripts, request sniffing, parser pages, its own in-page buttons | The WebView's layout, address bar, history |
| **Tabs** | Several pages open at once, each finding its own media, with the memory they cost kept in hand | The tab strip |
| **Downloads** | Background download with a notification, pause/resume/retry/delete, resume after the app is killed or the phone restarts, HLS streams (incl. AES-128) remuxed to MP4 | The downloads screen |
| **Progress** | Every download's state and progress as a `Flow` | Rendering it |
| **Site policy** | A block list (adult sites, YouTube) that always applies, plus an optional supported-sites list | Choosing strict or open mode |

The module has **no UI of its own** except its notifications and the small download buttons it
draws inside web pages. It sends **no analytics**; the host observes states and reports what it wants.

**Package:** `com.markhoor.mediadownloader` · **minSdk** 24 · **compileSdk** 37 · Java 21 · Kotlin.
No DI framework: nothing to register in Koin/Hilt.

---

## 2. Adding it to a project

### 2.1 Gradle

**As a dependency**, which is how it is meant to be taken. A release is a git tag, and JitPack
serves it:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.github.tetsdks:mediadownloader:1.3.2")
    // The same library, same tags, from where it has always been published:
    // implementation("com.github.Dev-Husnain:MediaDownloaderLibrary:1.3.2")
}
```

That is the whole of it: the libraries below come with it, and so do its manifest entries and its
R8 rules. **The rest of this section is only for a project that keeps the module's source itself**
- a fork, or a build that cannot reach JitPack - where `media_downloader/` is copied into the
project root next to `app/`, added to `settings.gradle.kts` as `include(":media_downloader")` and
depended on as `implementation(project(":media_downloader"))`.

**4. Plugins.** The module uses three Gradle plugins. If the root `build.gradle.kts` doesn't
declare them yet, add them there (`apply false`):

```kotlin
// root build.gradle.kts
plugins {
    id("com.android.application") version "9.4.0" apply false
    id("com.android.library") version "9.4.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20" apply false
    id("com.google.devtools.ksp") version "2.3.11" apply false
}
```

AGP 9 compiles Kotlin by itself, so the module needs no `org.jetbrains.kotlin.android` plugin.
On an older AGP (8.x), add `id("org.jetbrains.kotlin.android")` to the module's plugins as well.
The KSP version must match the project's Kotlin version.

**5. The module's own `build.gradle.kts`.** It ships written against this project's version
catalog (`libs.…`). In a project without that catalog, **replace the file with this one**, which
uses the same libraries with direct coordinates:

```kotlin
// media_downloader/build.gradle.kts
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.markhoor.mediadownloader"
    compileSdk = 37

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions {
        unitTests {
            // Library code logs through android.util.Log; tests should fail on assertions, not on that.
            isReturnDefaultValues = true
        }
    }
}

dependencies {
    // Network: Ktor on OkHttp, with JSON
    implementation("io.ktor:ktor-client-core:3.6.0")
    implementation("io.ktor:ktor-client-okhttp:3.6.0")
    implementation("io.ktor:ktor-client-content-negotiation:3.6.0")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    // AndroidX
    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.work:work-runtime-ktx:2.11.2")

    // Room (downloads database) - the compiler runs through KSP
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Tests - only needed to run the module's own tests
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("io.ktor:ktor-client-mock:3.6.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.activity:activity:1.13.0")
}
```

Kotlin coroutines (`kotlinx-coroutines-core` / `-android` 1.11.0) come in through these libraries
and need no line of their own.

**The libraries, one per line**, if the host only wants to see what the module brings or align
versions with its own:

| Library | Version | Used for |
|---|---|---|
| `io.ktor:ktor-client-core` | 3.6.0 | HTTP client |
| `io.ktor:ktor-client-okhttp` | 3.6.0 | Ktor engine (OkHttp) |
| `io.ktor:ktor-client-content-negotiation` | 3.6.0 | JSON bodies |
| `io.ktor:ktor-serialization-kotlinx-json` | 3.6.0 | JSON bodies |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.11.0 | Parsing site answers |
| `androidx.core:core-ktx` | 1.19.0 | Notifications, context helpers |
| `androidx.lifecycle:lifecycle-viewmodel-ktx` | 2.11.0 | The module's ViewModels |
| `androidx.lifecycle:lifecycle-runtime-ktx` | 2.11.0 | Lifecycle-bound browser |
| `androidx.work:work-runtime-ktx` | 2.11.2 | Background downloads |
| `androidx.room:room-ktx` | 2.8.5 | Downloads database |
| `androidx.room:room-compiler` (ksp) | 2.8.5 | Room code generation |

| Plugin | Version |
|---|---|
| `com.android.library` | 9.4.0 |
| `org.jetbrains.kotlin.plugin.serialization` | 2.4.20 (= the project's Kotlin) |
| `com.google.devtools.ksp` | 2.3.11 |

If the host already uses one of these libraries at another version, Gradle picks the higher one.
Keep **Ktor's four artifacts on one version**, and Room's two on one version.

**Using a version catalog instead?** Add these to `gradle/libs.versions.toml` and keep the module's
shipped `build.gradle.kts` as it is:

```toml
[versions]
agp = "9.4.0"
kotlin = "2.4.20"
ksp = "2.3.11"
ktorClientAndroid = "3.6.0"
kotlinxSerializationJson = "1.11.0"
coreKtx = "1.19.0"
lifecycleViewmodel = "2.11.0"
workRuntime = "2.11.2"
roomKtx = "2.8.5"
junit = "4.13.2"
kotlinxCoroutines = "1.11.0"
junitVersion = "1.3.0"
espressoCore = "3.7.0"
activity = "1.13.0"

[libraries]
ktor-client-core = { module = "io.ktor:ktor-client-core", version.ref = "ktorClientAndroid" }
ktor-client-okhttp = { module = "io.ktor:ktor-client-okhttp", version.ref = "ktorClientAndroid" }
ktor-client-content-negotiation = { module = "io.ktor:ktor-client-content-negotiation", version.ref = "ktorClientAndroid" }
ktor-serialization-kotlinx-json = { module = "io.ktor:ktor-serialization-kotlinx-json", version.ref = "ktorClientAndroid" }
ktor-client-mock = { module = "io.ktor:ktor-client-mock", version.ref = "ktorClientAndroid" }
kotlinx-serialization-json = { module = "org.jetbrains.kotlinx:kotlinx-serialization-json", version.ref = "kotlinxSerializationJson" }
androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
androidx-lifecycle-viewmodel-ktx = { module = "androidx.lifecycle:lifecycle-viewmodel-ktx", version.ref = "lifecycleViewmodel" }
androidx-lifecycle-runtime-ktx = { module = "androidx.lifecycle:lifecycle-runtime-ktx", version.ref = "lifecycleViewmodel" }
androidx-work-runtime-ktx = { module = "androidx.work:work-runtime-ktx", version.ref = "workRuntime" }
androidx-room-ktx = { module = "androidx.room:room-ktx", version.ref = "roomKtx" }
androidx-room-compiler = { module = "androidx.room:room-compiler", version.ref = "roomKtx" }
junit = { group = "junit", name = "junit", version.ref = "junit" }
kotlinx-coroutines-test = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-test", version.ref = "kotlinxCoroutines" }
androidx-junit = { group = "androidx.test.ext", name = "junit", version.ref = "junitVersion" }
androidx-espresso-core = { group = "androidx.test.espresso", name = "espresso-core", version.ref = "espressoCore" }
androidx-activity = { group = "androidx.activity", name = "activity", version.ref = "activity" }

[bundles]
ktor-app = ["ktor-client-core", "ktor-client-content-negotiation", "ktor-serialization-kotlinx-json", "ktor-client-okhttp"]

[plugins]
android-library = { id = "com.android.library", version.ref = "agp" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
```

R8 rules ship with the module (`consumer-rules.pro`); the host adds nothing.

### 2.2 Manifest — merged automatically

The module's manifest adds these to the host's; **no manifest edits are needed**:

| Entry | Why |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Parsing and downloading; waiting for a connection |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` | A download keeps running in the background |
| `POST_NOTIFICATIONS` | Download notifications (Android 13+) |
| `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="29"`) | Saving into `Download/` on Android 9 and 10 |
| `SystemForegroundService` with `foregroundServiceType="dataSync"` | WorkManager's foreground service, required from Android 14 |

**One host attribute is needed for Android 10:** files are written with plain file access into
the public `Download/` folder, which on API 29 requires

```xml
<application android:requestLegacyExternalStorage="true" ... >
```

### 2.3 Runtime permissions the host asks for

The module **declares** permissions but never **requests** them; asking is a UI decision.

| Permission | When | If refused |
|---|---|---|
| `POST_NOTIFICATIONS` | Android 13+ | Downloads still run; no notification is shown |
| `WRITE_EXTERNAL_STORAGE` | Android 9 and 10 only | `download` refuses with `DownloadException.StorageNotWritable`; ask `storageRefusalOrNull()` first (§6.2) |

Ask for them before the first download, e.g. when the user taps "Download".

---

## 3. Initializing

Call `initialize` **once, in `Application.onCreate`**. That's not optional: WorkManager can start a
download in a fresh process (after a reboot, or after Android killed the app) before any screen
exists, and the download worker needs the module to be initialized.

```kotlin
class MyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MediaDownloader.initialize(
            this,
            MediaDownloaderConfig(
                strictSupportedSitesOnly = true,
                twitterApiKey = BuildConfig.TWEELOAD_API_KEY.ifBlank { null },
                notificationActivity = MainActivity::class.java,
            ),
        )
    }
}
```

`initialize` is cheap and safe on the main thread. It only creates the module. The database,
WorkManager, the network client and the device check are built on a background thread straight
after, and unfinished downloads are handed back to WorkManager.

Calling it again does nothing: **the first call's config is kept**. It throws
`IllegalArgumentException` if the config cannot work (see below).

### 3.1 `MediaDownloaderConfig`

Passed once to `initialize`, and changeable afterwards with `MediaDownloader.reconfigure` for all
but four of its settings - see §4.5.

```kotlin
data class MediaDownloaderConfig(
    val strictSupportedSitesOnly: Boolean = true,
    val extraBlockedHosts: Set<String> = emptySet(),
    val twitterApiKey: String? = null,
    val instagramCookie: String? = null,
    val downloadFolderName: String = "All Video Downloader",
    @DrawableRes val notificationIcon: Int = android.R.drawable.stat_sys_download,
    val performanceMode: PerformanceMode = PerformanceMode.Auto,
    val notificationActivity: Class<out Activity>? = null,
    val allowYouTube: Boolean = false,
    val allowAdultSites: Boolean = false,
    val extraSources: List<MediaSource> = emptyList(),
    val guardCarrierProxies: Boolean = true,
)
```

| Field | Default | Meaning |
|---|---|---|
| `strictSupportedSitesOnly` | `true` | `true`: downloads are offered only on the built-in supported sites (§9.3). `false`: on any site where media is found. Blocked sites are refused **either way**. |
| `extraBlockedHosts` | empty | Hosts to refuse **in addition to** the built-in block list, e.g. `setOf("example.com")` (subdomains included). Always refused; the allow switches below never lift them. |
| `twitterApiKey` | `null` | The tweeload api key for X/Twitter links. Without it an X link has no reader of this module's own and falls to the third-party backup (§9.7), which reads some posts and is not ours to rely on - so set the key for X to work properly. Keep it out of source control (§8.9). |
| `instagramCookie` | `null` | An Instagram `Cookie` header to read posts with **when the user has not signed in to Instagram in the browser**. Instagram shows a signed-out request no media at all, so without a session no post can be read (§9.6). The user's own session always wins; this is only the fallback, and only for `instagram.com`. **It is a session, not an api key** - read the warning in §9.6 before using it. |
| `downloadFolderName` | `"All Video Downloader"` | The folder under the public `Download/` directory. **Must be one folder name**, not blank, no `/`, or `initialize` throws. |
| `notificationIcon` | system download icon | Small icon of the download notifications; use a monochrome drawable. **Must not be 0**, or `initialize` throws. |
| `performanceMode` | `Auto` | How hard the module may work the device (§3.2). |
| `notificationActivity` | `null` | The screen a notification tap opens, with `MediaDownloader.EXTRA_DOWNLOAD_ID`. When `null`, the launcher activity is used. Set it when your launcher is a splash screen that would not pass the extra on. |
| `allowYouTube` | `false` | Offer downloads from YouTube (its pages and player hosts). **Google Play removes apps that download from YouTube: keep `false` in any build published there.** See §9.3. |
| `allowAdultSites` | `false` | Offer downloads from adult sites (the built-in list, their mirrors, hosts named after them). **Play's sexual-content policy doesn't allow this: keep `false` in any build published there.** See §9.3. |
| `extraSources` | empty | Readers your app brings for links this module does not read itself (§3.3). |
| `guardCarrierProxies` | `true` | Put a guard in front of the device's own proxy list **for the whole process**, so a carrier's APN proxy cannot kill your app. Some carriers write a name rather than a host there - `Non défini `, `mytelnet ` - and OkHttp refuses a hostname with whitespace by throwing on its own thread, where nothing can catch it. The guard asks OkHttp itself which names it would refuse and drops only those, so a request that needed that proxy fails as a *failed request* rather than as a dead process. It covers your own clients and your sdks', not only this module's, and it is installed in `initialize` - **so call `initialize` before you build any http client**. A client takes the process's selector when it is built, so an sdk that starts from a `ContentProvider` (Firebase among them) runs earlier and is not covered. Set `false` to own that decision yourself; this module's own clients carry the same guard either way. |

`toString()` never prints the api key or the cookie; it shows `twitterApiKey=set` / `none` and
`instagramCookie=set` / `none`.

**A Play Store build and a build for elsewhere.** Keep the switches out of remote config; set them
per build, so the Play build cannot turn them on. For example, with a product flavor:

```kotlin
// app/build.gradle.kts
android {
    flavorDimensions += "store"
    productFlavors {
        create("play") {
            dimension = "store"
            buildConfigField("boolean", "ALLOW_YOUTUBE", "false")
            buildConfigField("boolean", "ALLOW_ADULT_SITES", "false")
        }
        create("direct") {
            dimension = "store"
            buildConfigField("boolean", "ALLOW_YOUTUBE", "true")
            buildConfigField("boolean", "ALLOW_ADULT_SITES", "true")
        }
    }
}
```

```kotlin
MediaDownloaderConfig(
    allowYouTube = BuildConfig.ALLOW_YOUTUBE,
    allowAdultSites = BuildConfig.ALLOW_ADULT_SITES,
)
```

### 3.2 `MediaSource` — bringing your own reader

Some links cannot be read by this library: the code would need a licence the library must not take
on, or a key it must not hold, or the site matters to one app and nobody else. `extraSources` is the
seam for those. A source says which hosts it reads and hands back a `MediaModel`; everything after
that is the module's own work - the answer is sized, a playlist is expanded into its encodes, the
download engine fetches and merges it, and on that site's feeds a card hands over the post's own
page instead of the feed's.

```kotlin
interface MediaSource {
    /** Registrable domains: "example.com" covers "m.example.com" too. */
    val hosts: Set<String>

    /** Whether this link names one piece of media you can read. Asked before anything is fetched. */
    fun handles(url: String): Boolean = true

    /** The media behind [url], or null when there is none. Called off the main thread; may throw. */
    suspend fun read(url: String): MediaModel?
}
```

```kotlin
class ExampleSource : MediaSource {
    override val hosts = setOf("example.com")

    // Only its posts. Without this the site's feed reads as a page holding one video.
    override fun handles(url: String) = url.contains("/watch/")

    override suspend fun read(url: String): MediaModel? {
        val video = myApi.lookUp(url) ?: return null
        return MediaModel(
            title = video.name,
            thumbnailUrl = video.cover,
            qualities = video.files.map {
                MediaQualityModel(url = it.url, label = it.label, type = MediaType.Video)
            },
            sourceUrl = url,
            durationMillis = video.seconds * 1_000,
        )
    }
}

MediaDownloader.initialize(this, MediaDownloaderConfig(extraSources = listOf(ExampleSource())))
```

A source that also reads **collections** - a playlist, an album, a board - implements
`MediaCollectionSource` on the same class:

```kotlin
interface MediaCollectionSource {
    /** Asked first, by link alone: a link this claims is never read as one piece of media. */
    fun handlesCollection(url: String): Boolean

    /** What it lists, or null when it holds nothing. */
    suspend fun readCollection(url: String): MediaCollectionModel?
}
```

What comes back is a list of **links**, not of downloads. Each entry is read for its own qualities
when its turn to be fetched comes - see §4.4 - which is what lets a playlist of any length answer
as quickly as a single video, and what keeps its urls fresh: a site mints them for whoever asked
and they go stale within hours.

Five rules to know:

- **Write `handles` whenever the site is more than its posts.** The module asks it to tell a post's
  own page from the rest of the site: a page that names one video is read as that video, while a
  feed, a channel or a search page is a list of *other* pages, where a press means "read the card I
  pressed". A source that claims every link on its hosts makes the feed itself look like a video -
  one button appears on the feed where there should be one per card.
- **The module's own readers win.** A source whose hosts name a site this library already reads is
  never asked for it; nothing a host app supplies can quietly stand in for Instagram or TikTok.
- **Site access still decides.** A source's hosts count as supported, so `strictSupportedSitesOnly`
  does not refuse them - but a blocked site stays blocked. YouTube is blocked unless `allowYouTube`
  is on, whatever source is supplied for it.
- **Throwing is finding nothing.** A failure is caught and the link is answered as unparseable, the
  same as for the module's own readers. Cancellation is honoured.
- **Headers travel on the qualities**, and the first quality's are used for the download, which is
  how the module's own readers work too. `MediaModel.sourceUrl` is ignored - the link that was asked
  for is what the download records.

### 3.3 `PerformanceMode`

```kotlin
enum class PerformanceMode { Auto, Standard, LowEnd }
```

| Value | Behaviour |
|---|---|
| `Auto` | Low-end treatment when Android reports a low-RAM device, the app heap is ≤ 128 MB, total memory ≤ 3 GB, or the CPU has ≤ 4 cores; full speed otherwise. |
| `Standard` | Full parallelism (8 parts per file, 8 stream pieces), normal page-scan pace, whatever the device. |
| `LowEnd` | Half the parallelism, slower page scans, smaller response caps, no button animation, whatever the device. |

---

## 4. `MediaDownloader` — the entry point

```kotlin
object MediaDownloader
```

Every member is **safe to call from any thread**. Suspend functions switch to a background
thread themselves, so calling them from `lifecycleScope` / `viewModelScope` on the main thread is
fine. Before `initialize`:
- functions returning `Result` fail with `MediaDownloaderNotInitializedException`;
- the others throw it.

### 4.1 Constants and state

| Member | Type | Description |
|---|---|---|
| `EXTRA_DOWNLOAD_ID` | `const val String` | Intent extra (a `Long`) on the intent a download notification opens the app with. Value: `"com.markhoor.mediadownloader.DOWNLOAD_ID"`. |
| `isInitialized` | `Boolean` | Whether `initialize` has run. |
| `initialize(context, config)` | `Unit` | See §3. |
| `config` | `MediaDownloaderConfig` | The configuration in force: `initialize`'s with whatever `reconfigure` has changed since. Throws before `initialize`. |
| `reconfigure(change)` | `Set<FixedSetting>` | Changes the configuration after start; see §4.5. |
| `reconfigure(config)` | `Set<FixedSetting>` | The same, given the configuration to use rather than a change to make. |
| `incognitoPrivacy` | `IncognitoPrivacy` | How private an incognito page can be on **this** device; see §7.5. Throws before `initialize`. |

### 4.2 Links

```kotlin
fun siteAccess(url: String): SiteAccess
fun isAllowed(url: String): Boolean
suspend fun parse(text: String): Result<MediaModel>
suspend fun read(text: String): Result<ParsedLink>
```

| Function | Returns | Notes |
|---|---|---|
| `siteAccess(url)` | `Allowed`, `Blocked` or `Unsupported` | Whether downloads may be offered for that url's site under the current config. Cheap; fine on the main thread. |
| `isAllowed(url)` | `Boolean` | Shorthand for `siteAccess(url) == SiteAccess.Allowed`. Use it to decide whether to show a "download" affordance for a link. |
| `parse(text)` | `Result<MediaModel>` | Reads the media behind a link. `text` may be a bare url or text containing one (a share from another app). On failure the exception is always a `MediaParseException` (§6.1). Every quality is labelled and, where possible, sized. |
| `read(text)` | `Result<ParsedLink>` | The same, for a host that does not know what it was handed: `ParsedLink.One` is a piece of media, `ParsedLink.Many` a collection - a playlist, an album - listing links to read later (§4.4). Use this rather than `parse` when a link may be either; `LinkParseViewModel` already does. |

Sites the parser reads directly (paste or share a link): **Facebook, Instagram, Threads (incl. the
`/share/` link its own share sheet hands out), TikTok,
X/Twitter (needs the key), Pinterest (incl. `pin.it`), Dailymotion, LinkedIn (incl. `lnkd.in`),
IMDb**, and - only while
`allowAdultSites` is on, and refused as `SiteBlocked` otherwise, which is the default - **the tube
sites**, through one generic reader rather than a scraper each.

Behind the readers for Facebook, Instagram, Threads, TikTok, X, LinkedIn and Pinterest sits a
third-party resolver as a **backup**: raced with them, but only ever taken when every one of them
came back empty. It is what reads an Instagram post for a user who is not signed in. §9.7 is worth
reading before relying on it.

Facebook, Instagram, Threads, TikTok and IMDb can also be read with **the browser's own cookies**,
when the reader has been signed in there in `MediaBrowser`: a post shared with friends, one inside a
group, or a video a private account left up for its followers is then read as that reader sees it.
Nothing is asked of the host app. On most of them a public post is still read as a stranger - the
session is the second question, asked only when the first comes back empty, because some of these
sites answer a stranger more fully than a reader - so signed out every request goes as it always
did. **Instagram is no longer one of those:** it shows a signed-out request no media at all, so
every Instagram reader asks with the session from the start (§9.6). A link
pasted with no browsing behind it has no session to borrow, and a post the site itself refuses to
show has nothing behind it either way - including a Facebook group's post, which Facebook shows to
no one outside the group: the link fails as `MediaNotFound` rather than hand over the group's cover
photo, and `MediaBrowser`, which reads the post as it is drawn, still gets it.

That reader recognises the few players those thousands of sites are built on, in the order they
know the most: the `flashvars` object (Aylo's network - PornHub, RedTube, YouPorn, Tube8), the
`html5player.setX(…)` calls (xVideos, XNXX), the schema.org `VideoObject` most tube pages carry for
search engines (eporner and many more), and Open Graph last. Whatever it finds, it drops advert
urls: a watch page plays a pre-roll, and that file is often the only one on the page until the
video is asked for.

A site that hands its player **encrypted** urls (xHamster) is read by none of these. The link then
fails as `MediaNotFound` and the page is left to the browser, which can watch what the player
actually fetches - so offer "open in browser" on a failure rather than treating it as unsupported.

> Networks that filter these sites mostly reset the connection rather than answer, which looks like
> "no media behind that link". The module asks again a few times before giving up, and an app that
> loads thumbnails itself may want to do the same - covers come from the same filtered hosts, and
> some sites serve them as AVIF.

### 4.3 Collections - playlists and the like

```kotlin
fun downloadCollection(collection: MediaCollectionModel, preferredQuality: String? = null)
fun collectionProgress(): StateFlow<CollectionProgress>

suspend fun pauseCollection(title: String): Result<Int>
suspend fun resumeCollection(title: String): Result<Int>
```

`read(text)` answers `ParsedLink.Many` when a link names many pieces of media. What comes back is a
list of **links and their titles, in the collection's own order** - nothing has been fetched beyond
the list itself.

`downloadCollection` **queues every entry at once** - a row per video from the first moment, before
anything has been read. A reader who asks for a fifty-video playlist sees fifty downloads waiting
their turn rather than a handful that trickle into being, and the rest survive the app being killed
like any other download, because they are rows.

What an entry *is* - its qualities, its file, its real name and size - is read **by the download
itself, when its turn comes**. Until then the row carries only the video's page, and its quality
label is the one being aimed for. That is also what keeps the urls usable: a site mints a video's
urls for whoever asked and they go stale within hours, so a playlist read up front would have its
tail expired before it was reached.

What the module does with each entry:

| | |
|---|---|
| **Folder** | `Download/<root>/Websites/<collection title>/` - its own folder, named after it |
| **Name** | `01 - <video title>`, `02 - …`, as wide as the collection is long, **in the collection's order** - which is what keeps the order visible, since the downloads will not finish in it |
| **Quality** | `preferredQuality` is a label to aim for (`"720p"`); an entry that does not offer it gets the closest it does - the tallest that is no taller, else the smallest above |
| **Failures** | an entry whose page turns out to hold nothing fails like any other download - with its own row, its own reason, and the rest carrying on |

The downloads themselves are ordinary downloads: they appear in `observeDownloads()`, pause,
resume and delete like any other. `collectionProgress()` is only about *queueing* them, which takes no
network and is over in a moment; what to show while they run is the downloads themselves.

**A whole collection at once.** `pauseCollection(title)` pauses every download of it that can be
paused, `resumeCollection(title)` carries them all on, and both answer with how many moved. The
title is the collection's own, which is what its downloads carry as `DownloadModel.collectionTitle`.
Nothing of the collection lives outside the database, so a paused playlist is still a paused
playlist after the app has been killed and started again.

```kotlin
when (val parsed = MediaDownloader.read(pasted).getOrThrow()) {
    is ParsedLink.One -> showQualities(parsed.media)
    is ParsedLink.Many -> MediaDownloader.downloadCollection(parsed.collection, "720p")
}
```

Which links count as collections is up to the sources the host supplies (§3.2); the module reads
none of its own.

### 4.4 Downloads

```kotlin
suspend fun download(request: DownloadRequest): Result<Long>
suspend fun download(
    media: MediaModel,
    quality: MediaQualityModel,
    fileName: String? = null,
    siteFolder: String? = null,
): Result<Long>

fun observeDownloads(): Flow<List<DownloadModel>>
fun observeDownload(id: Long): Flow<DownloadModel?>

suspend fun pause(id: Long): Result<Unit>
suspend fun resume(id: Long): Result<Unit>
suspend fun delete(id: Long, deleteFile: Boolean = false): Result<Unit>
```

| Function | Returns | Behaviour and failures |
|---|---|---|
| `download(request)` | the new download's **id** | Starts it in the background with a progress notification. Fails with `DownloadException.SiteBlocked` if the page, the media or the sound url is on a blocked site, and with `DownloadException.InvalidMediaUrl` if the url is not http(s). An unsupported (but not blocked) site is **not** refused here: whether to offer a download was decided earlier. |
| `download(media, quality, fileName, siteFolder)` | id | Convenience for one of a `MediaModel`'s qualities. `fileName`: the name without extension (the title when `null`). `siteFolder`: see `DownloadRequest.siteFolder`. |
| `observeDownloads()` | `Flow<List<DownloadModel>>` | Every download, **newest first**, re-emitted on every change (progress about once a second while running). Only emits when something actually changed. |
| `observeDownload(id)` | `Flow<DownloadModel?>` | One download; emits `null` once it is deleted. |
| `pause(id)` | `Result<Unit>` | Pauses a `Queued`, `Downloading` or `WaitingForNetwork` download. Parts already fetched are kept. Fails with `NotFound`, or `InvalidState` if it is already paused, completed or failed. |
| `resume(id)` | `Result<Unit>` | Carries on a `Paused` download, retries a `Failed` one from where it stopped, or retries a `WaitingForNetwork` one now. Fails with `NotFound` or `InvalidState` (e.g. a completed one). |
| `delete(id, deleteFile)` | `Result<Unit>` | Stops and removes the download and its temporary files. With `deleteFile = true`, a **completed** download's file is deleted too. Fails with `NotFound`. |

The observe functions throw `MediaDownloaderNotInitializedException` when called before
`initialize`. They open the database on a background thread when collected, so creating a
ViewModel that holds one on the main thread is fine.

Concurrent calls are safe: when two callers pause/resume/delete the same download at once, exactly
one wins and the other gets `InvalidState` or `NotFound`.

---

### 4.5 Changing the configuration after start

For a settings screen: a block lifted, strict mode left, a fresh Instagram session, another download
folder or notification icon. Copy what is in force and change the one thing:

```kotlin
MediaDownloader.reconfigure { it.copy(allowAdultSites = true) }
// or, equivalently
MediaDownloader.reconfigure(MediaDownloader.config.copy(allowAdultSites = true))
```

The change is in force from the next question asked of it - the browser screens and the downloads
already running included. Nothing is rebuilt, nothing in flight is stopped, and the lambda runs
under the module's own lock, so reading and replacing cannot be split by another caller.

**Four settings cannot change**, because something built once from each is already in use by the
time you call. Each keeps the value `initialize` was given and is named in the answer; everything
else in the same call is applied either way, so one unchangeable setting never costs a call its
other changes.

```kotlin
val fixed = MediaDownloader.reconfigure { it.copy(allowYouTube = true, performanceMode = LowEnd) }
// fixed == setOf(FixedSetting.PerformanceMode)   -- and allowYouTube is on.
```

| `FixedSetting` | Why |
|---|---|
| `PerformanceMode` | How many parts a download is fetched in, how many sizes are probed at once and how often a page is scanned are read when each of those is built. |
| `ExtraSources` | They decide which hosts count as supported and which reader answers for a link, both settled when the scrapers were wired together. |
| `GuardCarrierProxies` | A process-wide default OkHttp copies when a client is built, so a change would miss every client that already has one. |
| `TwitterApiKey` | Whether X links have a reader at all is decided when the scrapers are wired: with no key there is no X reader to hand a link to. |

A configuration that cannot work is refused the same way `initialize` refuses one
(`IllegalArgumentException`, with the reason), and what was in force stays in force.

## 5. Models

All public models are Kotlin `data class`es / `enum`s in `com.markhoor.mediadownloader.domain.models`.

### 5.1 `MediaModel` — media found behind a link or on a page

```kotlin
data class MediaModel(
    val title: String,
    val thumbnailUrl: String?,
    val qualities: List<MediaQualityModel>,
    val sourceUrl: String,
    val durationMillis: Long? = null,
)
```

| Field | Meaning |
|---|---|
| `title` | The post's own name, already cleaned: entities decoded, site suffixes (" \| Facebook") and page decoration removed. May be empty when the site gives none; show your own fallback. |
| `thumbnailUrl` | Artwork to show, when the site has any: an `https` image or a small `data:image/` url. Load it with Glide/Coil as usual - but **send a browser `User-Agent` with it**. Some sites refuse a picture to a request carrying an http library's own name: Wikimedia answers `okhttp/4.x`, which Coil sends by default, with `403`, so the artwork came back as an empty square while the download of the very same file worked. The demo does this in `MediaThumbnail`. |
| `qualities` | Every downloadable version, **in the order to list them** (best first for streams). |
| `sourceUrl` | The page or link it was found on. |
| `durationMillis` | Running time, in milliseconds, for a video. Taken from whatever knows it: the site's own answer, else the stream's playlist, else the player the reader pressed. `null` for a picture, a live stream, and a video nothing could say a length for. |

### 5.2 `MediaCollectionModel` — a playlist, as a list of links

```kotlin
data class MediaCollectionModel(
    val title: String,
    val sourceUrl: String,
    val items: List<MediaCollectionItem>,
)

data class MediaCollectionItem(
    val url: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val durationMillis: Long? = null,
)

sealed interface ParsedLink {
    data class One(val media: MediaModel) : ParsedLink
    data class Many(val collection: MediaCollectionModel) : ParsedLink
}

data class CollectionProgress(
    val title: String = "",
    val added: Int = 0,
    val failed: Int = 0,
    val total: Int = 0,
    val isAdding: Boolean = false,
    val isPaused: Boolean = false,
)
```

`title` is also the folder the collection's downloads are saved in, and `items` is in the order the
collection lists them - the order they are numbered and queued in. Nothing in `items` has been
fetched; each entry is read when its turn comes (§4.3).

### 5.3 `MediaQualityModel` — one downloadable version

```kotlin
data class MediaQualityModel(
    val url: String,
    val label: String,
    val type: MediaType,
    val sizeBytes: Long? = null,
    val audioUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
)
```

| Field | Meaning |
|---|---|
| `url` | The file or HLS playlist. Opaque to the host: pass it back in a download, don't open it yourself. |
| `label` | What to call it: `1080p`, `720p`, `HD`, `SD`, `Watermark`, `Image`, `Media_2` (carousel item), `Page 2`… |
| `type` | `Video`, `Image` or `Audio`. |
| `sizeBytes` | Size when known. For a stream it is an estimate (show it as `~12 MB`); `null` when unknown. |
| `audioUrl` | Separate sound, for a quality that keeps it apart - common above the lowest resolution. The download fetches both and joins them; if the sound cannot be had, the video is still saved. |
| `headers` | Request headers the download needs (`Referer`, `User-Agent`, cookies). Keep them with the quality; `download(media, quality)` passes them on. |

### 5.4 `MediaType`

```kotlin
enum class MediaType { Video, Image, Audio }
```

### 5.5 `DownloadRequest` — what to download

Use `MediaDownloader.download(media, quality)` in most cases. Build a request directly when the
media did not come from the module (your own content, e.g. Shorts) or to add a download paused.

```kotlin
data class DownloadRequest(
    val mediaUrl: String,
    val type: MediaType,
    val title: String,
    val sourceUrl: String,
    val thumbnailUrl: String? = null,
    val qualityLabel: String = "",
    val audioUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val fileName: String? = null,
    val startPaused: Boolean = false,
    val siteFolder: String? = null,
    val expectedSizeBytes: Long? = null,
) {
    companion object {
        fun of(media: MediaModel, quality: MediaQualityModel, fileName: String? = null, siteFolder: String? = null): DownloadRequest
    }
}
```

| Field | Meaning |
|---|---|
| `mediaUrl` | The file or HLS playlist (`http`/`https`). Whether it is a stream is detected; a "file" that turns out to be a playlist is downloaded as a stream. **May be blank**, and then `sourceUrl` is read for the file when the download's turn comes - which is how a playlist is queued whole (§4.3). `qualityLabel` is then the quality to aim for rather than the one it turned out to be. |
| `type` | Picks the extension when the url has none; the final extension is corrected from the file's first bytes. |
| `title` | Shown in the notification and the model; stored up to 1,000 characters. |
| `sourceUrl` | The page; it picks the site folder and is checked against the block list. |
| `thumbnailUrl` | Kept only if it is an image (an `.m3u8`/video url is dropped). |
| `qualityLabel` | Stored for display. |
| `audioUrl`, `headers` | As in `MediaQualityModel`. |
| `fileName` | The name without extension; the title when `null`. Unsafe characters are replaced, it is cut to 50 characters, a trailing media extension is dropped, and a free name is picked (`name (1).mp4`). |
| `startPaused` | Add it as `Paused`; start it with `resume`. Used to carry downloads over from an older app version. |
| `siteFolder` | A folder under `Websites/` to save in, overriding the one picked from `sourceUrl`. One folder name, never a path. |
| `expectedSizeBytes` | The size the user was shown before downloading (for a stream, an estimate). Progress starts from it, so the download shows the same size as the quality list until the real size is known. `DownloadRequest.of` / `download(media, quality)` fill it from `quality.sizeBytes`. |

### 5.6 `DownloadModel` — one download, as the host shows it

```kotlin
data class DownloadModel(
    val id: Long,
    val title: String,
    val fileName: String,
    val filePath: String,
    val sourceUrl: String,
    val thumbnailUrl: String?,
    val type: MediaType,
    val qualityLabel: String,
    val state: DownloadState,
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val errorMessage: String?,
    val createdAtMillis: Long,
    val isMediaGone: Boolean,
    val collectionTitle: String?,
    val bytesPerSecond: Long?,  // measured while running, null otherwise
) {
    val progressPercent: Int?   // 0–100, or null while the size is unknown
    val remainingMillis: Long?  // how much longer the bytes will take, null when it cannot be said
}
```

| Field | Meaning |
|---|---|
| `id` | Stable id; use it for `pause/resume/delete/observeDownload`. |
| `fileName`, `filePath` | Where the file is, or will be once complete. The name can change at completion (extension corrected, or a free name taken), so read it again from the completed model. |
| `downloadedBytes`, `totalBytes` | Progress. `totalBytes` is `null` when unknown; for a stream it is an estimate that firms up. |
| `errorMessage` | Why the last attempt failed, while `Failed` or retrying. Technical text; show your own message. |
| `isMediaGone` | The download failed because the media was never there to take - a private or deleted post, a link already spent - rather than because something went wrong on the way. Say so instead of offering a retry: trying again is told the same thing. |
| `collectionTitle` | The playlist or album this was queued as part of (§4.3), or `null` for a download asked for on its own. Downloads sharing one belong together on screen: one press queued them, one folder holds them. Group them into a single row - how many are saved, what they add up to - that opens to show the videos, rather than fifty rows the reader did not ask for one at a time. |
| `progressPercent` | Convenience: 0–100 or `null`. |
| `bytesPerSecond` | How fast it is going right now, smoothed over the last few seconds. `null` whenever there is nothing honest to say: anything not downloading, the first second of one (a speed needs two readings), and a download whose process was killed until it reports again. **Measured, not stored** - it is not a database column, so it is `null` after a restart until the download says something. |
| `remainingMillis` | Roughly how much longer the **bytes** will take. `null` when the size is unknown, nothing is moving, or what is left would be over in a moment. |

**`remainingMillis` is the bytes, not the download.** After the last byte comes `Finishing` - the
video joined to its sound, a stream's pieces stitched, the file copied into the public folder -
and on a long video that is a real wait nothing can see coming, so this is `null` there rather
than zero. Show "Finishing" in that state, not a countdown that has run out. On a stream it is an
estimate twice over, because `totalBytes` is itself an estimate until the last segment is in: it
firms up as it goes rather than falling steadily.

There is no estimate for a collection as a whole. Its remaining entries have not been read yet, so
their sizes are unknown, and summing them would be a guess shown as a number.

### 5.7 `DownloadState`

```kotlin
enum class DownloadState { Queued, Downloading, Finishing, Paused, WaitingForNetwork, Completed, Failed;
    val isActive: Boolean
    val canPause: Boolean }
```

| State | Meaning | Allowed actions |
|---|---|---|
| `Queued` | Waiting for its turn or for the system to run it | pause, delete |
| `Downloading` | Running | pause, delete |
| `Finishing` | Every byte is here and the file is being written: a video and its sound joined, a stream's pieces stitched, the result moved into the public folder | delete |
| `WaitingForNetwork` | Lost its connection; continues by itself when one is back | pause, resume (retry now), delete |
| `Paused` | Paused by the user (or imported paused) | resume, delete |
| `Completed` | File published | delete (optionally with the file) |
| `Failed` | Gave up after 5 failures, or the media can never be saved (protected stream) | resume (retry), delete |

`isActive` is `true` for `Queued`, `Downloading`, `Finishing` and `WaitingForNetwork`. **`canPause`
is the one to drive a pause button from** - it is `isActive` without `Finishing`, because a file
being written cannot be interrupted safely.

**Show `Finishing` as its own thing, not as progress.** There are no bytes left to count in it, so a
screen that keeps showing the last percentage says "100%" beside a pause button, which reads as a
download that has stalled. It is a moment on a short video and minutes on a long one: joining a
two-hour video's picture and sound, and copying the result into the public folder, is real work.

### 5.8 `SiteAccess`

```kotlin
enum class SiteAccess { Allowed, Blocked, Unsupported }
```

| Value | Meaning |
|---|---|
| `Allowed` | Downloads may be offered. |
| `Blocked` | YouTube or an adult site the config does not allow (both refused by default), or one of `extraBlockedHosts` (always). |
| `Unsupported` | Not on the supported list while `strictSupportedSitesOnly` is on, or not a web page. |

---

## 6. Errors

Every failure comes back as `Result.failure(...)` with one of these, so a `when` covers all cases.

### 6.1 `MediaParseException` (from `parse` and `LinkParseViewModel`)

```kotlin
sealed class MediaParseException(val url: String, message: String, cause: Throwable?) : Exception
```

| Subclass | When | Suggested host reaction |
|---|---|---|
| `SiteBlocked` | YouTube or an adult site not allowed by the config, or an extra blocked host | "Downloads aren't allowed from this site" |
| `SiteUnsupported` | Not a supported site in strict mode, or not a web link | Open it in the browser, or "Not supported" |
| `LinkNotRecognised` | An allowed site, but not a post (a feed, a profile, a home page), or X without a key | Open it in the browser, where the page can be scanned |
| `MediaNotFound` | Understood, but no media could be read (private, deleted, site changed); `cause` has the detail | "Couldn't find media", or open in the browser |
| `MediaNotFound` with **`needsSignIn == true`** | The site only shows a post to someone signed in, and there is no session to read it with - nothing was there to read, rather than nothing there (§9.6). A post known to be deleted is **not** flagged this way, where the module could tell (§9.6) | "Open it in the browser and sign in, then try again - or the post may no longer be there" - the same button, worth a different label. Say both: the module cannot always tell a post nobody is let in to see from one that is gone (§9.6) |

### 6.2 `DownloadException` (from `download`, `pause`, `resume`, `delete`)

```kotlin
sealed class DownloadException(message: String, cause: Throwable? = null) : Exception
```

| Subclass | Properties | When |
|---|---|---|
| `SiteBlocked` | `url` | Page, media or sound url on a blocked site |
| `InvalidMediaUrl` | `url` | Not http(s), or absurdly long |
| `NotFound` | `id` | No such download (never made, or deleted) |
| `InvalidState` | `id`, `state` | The action doesn't apply in this state (e.g. resuming a completed download) |
| `SchedulerUnavailable` | `cause` | From `download` and `resume` only. The device cannot run background downloads at all: WorkManager would not start on it. Seen on an Android 14 build whose framework is missing `JobScheduler.forNamespace`. Nothing to ask the user for and nothing you can change - show a plain "downloads aren't supported on this device" and log `cause`. The download is left in `Failed` saying the same thing, and `pause` and `delete` still succeed, since there was never a job to stop |
| `StorageNotWritable` | `path`, `refusal` | The download folder can't be written. `refusal` says what to do: `PermissionNotGranted` (ask for `WRITE_EXTERNAL_STORAGE`), `LegacyStorageDisabled` (add `requestLegacyExternalStorage="true"`, §2.2), `StorageUnavailable` (nothing to ask for) |

`StorageNotWritable` is decided by **writing to** the folder, not by reading the permission - on
Android 10 a granted permission with legacy storage off still can't write there, and a permission
check would report everything fine and then fail. Ask `storageRefusalOrNull()` before offering a
download, so the user gets a permission prompt instead of a failed download:


**Only `PermissionNotGranted` is the user's to act on.** `LegacyStorageDisabled` means they
already granted the permission and the manifest is missing the flag - read from the system with
`Environment.isExternalStorageLegacy()`, not guessed - so a permission prompt there asks them for
something they have done and cannot fix. Tell them downloads aren't working and fix the manifest;
the module also writes the reason to the log under `MediaDownloader`. The exception's `message` is
written for you, not for them - never show it in the UI.
```kotlin
MediaDownloader.storageRefusalOrNull()?.let { refused ->
    when (refused.refusal) {
        StorageRefusal.PermissionNotGranted -> askForStoragePermission()
        StorageRefusal.LegacyStorageDisabled -> Log.e(TAG, refused.message.orEmpty()) // your bug; never a prompt
        StorageRefusal.StorageUnavailable -> toast("Storage isn't available")
    }
    return
}
```

Database or scheduler errors, which are rare, come back as their own exception type, also inside
`Result.failure`.

### 6.3 `MediaDownloaderNotInitializedException`

An `IllegalStateException` for any call made before `initialize`. Returned as `Result.failure`
by `Result` functions, thrown by the others.

---

## 7. ViewModels for screens

Three ready-made AndroidX ViewModels. Each is obtained through its `Factory` (the constructors are
internal). Creating one on the main thread builds nothing heavy: dependencies are built on a
background thread on first use.

### 7.1 `LinkParseViewModel` — a paste/share screen

```kotlin
class LinkParseViewModel : ViewModel {
    val uiState: StateFlow<LinkParseUiState>
    fun parse(text: String)
    fun reset()
    companion object { val Factory: ViewModelProvider.Factory }
}

sealed interface LinkParseUiState {
    data object Idle
    data class Loading(val url: String)
    data class Success(val media: MediaModel)
    data class Failure(val error: MediaParseException)
}
```

- `parse(text)` starts reading; a newer call cancels an older one, so an old answer never replaces
  a newer one.
- `reset()` returns to `Idle` and drops any link still being read.

```kotlin
private val parseViewModel: LinkParseViewModel by viewModels { LinkParseViewModel.Factory }

lifecycleScope.launch {
    repeatOnLifecycle(Lifecycle.State.STARTED) {
        parseViewModel.uiState.collect { state ->
            when (state) {
                LinkParseUiState.Idle -> hideSheet()
                is LinkParseUiState.Loading -> showSpinner(state.url)
                is LinkParseUiState.Success -> showQualities(state.media)
                is LinkParseUiState.Failure -> when (state.error) {
                    is MediaParseException.SiteBlocked -> toast("Not allowed on this site")
                    else -> openInBrowser(state.error.url)
                }
            }
        }
    }
}
pasteButton.setOnClickListener { parseViewModel.parse(clipboardText) }
```

### 7.2 `DownloadsViewModel` — a downloads screen

```kotlin
class DownloadsViewModel : ViewModel {
    val uiState: StateFlow<DownloadsUiState>
    val events: Flow<DownloadsEvent>
    fun download(request: DownloadRequest)
    fun download(media: MediaModel, quality: MediaQualityModel, fileName: String? = null)
    fun pause(id: Long)
    fun resume(id: Long)
    fun delete(id: Long, deleteFile: Boolean = false)
    companion object { val Factory: ViewModelProvider.Factory }
}

sealed interface DownloadsUiState {
    data object Loading
    data class Content(val inProgress: List<DownloadModel>, val completed: List<DownloadModel>) {
        val isEmpty: Boolean
    }
}

sealed interface DownloadsEvent {
    data class Started(val id: Long)
    data class NotStarted(val error: Throwable)            // usually a DownloadException
    data class ActionFailed(val id: Long, val error: Throwable)
}
```

- `inProgress` holds everything not completed (running, waiting, paused, failed), newest first.
  `completed` holds finished downloads, newest first.
- A successful action shows up in `uiState` by itself; only failures come as `events`.
- `uiState` keeps collecting for 5 s after the screen stops, so a rotation doesn't restart it.
- `events` is a one-shot stream: **collect it once**, from the screen.

### 7.3 `BrowserViewModel` + `MediaBrowser` — a browser screen

```kotlin
class BrowserViewModel : ViewModel {
    val uiState: StateFlow<BrowserUiState>
    val events: Flow<BrowserEvent>
    @MainThread fun attach(webView: WebView, lifecycleOwner: LifecycleOwner,
                           webViewClient: WebViewClient? = null, webChromeClient: WebChromeClient? = null): MediaBrowser
    @MainThread fun createBrowser(context: Context, lifecycleOwner: LifecycleOwner,
                                  webViewClient: WebViewClient? = null, webChromeClient: WebChromeClient? = null): MediaBrowser
    @MainThread fun tabs(context: Context, lifecycleOwner: LifecycleOwner, homeUrl: String? = null,
                         webViewClient: WebViewClient? = null, webChromeClient: WebChromeClient? = null): BrowserTabs
    fun onDownloadButtonClick()
    companion object { val Factory: ViewModelProvider.Factory }
}
```

| Member | Description |
|---|---|
| `attach(webView, …)` | Drives **your own** WebView (from your layout). The module installs its own `WebViewClient`/`WebChromeClient`, forwards **every** callback to the ones you pass, and turns on JavaScript and DOM storage. **Don't call `webView.webViewClient = …` yourself afterwards**; pass your clients here instead. A browser attached before is detached first. |
| `createBrowser(context, …)` | The module creates the WebView; add `MediaBrowser.webView` to your layout. It's destroyed when `lifecycleOwner` is. |
| `tabs(context, …, homeUrl)` | Several pages at once - §7.4. The module creates every tab's WebView, so this is the `createBrowser` way of working, not `attach`. Call it **once per screen**; the tabs come back with it. `homeUrl` is the page a tab opens on when nothing else says what it should show. |

A WebView the module creates is also allowed to start media **without a tap**, and is given a wide
viewport. Detection has nothing to find until a player asks for its file, and many only do that on
play: with the WebView's defaults a video page sits on its poster and looks unsupported. A WebView
you pass to `attach` is left exactly as you configured it - set
`settings.mediaPlaybackRequiresUserGesture = false` yourself if you want the same behaviour.

> **Give the WebView a height that does not come from its content.** A WebView created by the
> module is set to `MATCH_PARENT`; one you create and `attach` is your own, so this is on you. A
> WebView measured as wrap content - including a view added to a Compose `AndroidView` with no
> layout parameters of its own - makes Chromium resolve `vh`, `dvh` and `svh` to **zero**, because
> a page may not size the view that is sizing it. Any site that lays its player out in `vh` then
> collapses: the video is fetched, decoded and playing in a box zero pixels high, so the page looks
> blank while the download button it produced works. If a page in your WebView renders empty,
> measure a `100vh` element before suspecting detection.
| `onDownloadButtonClick()` | Your floating download button was pressed; the page's media is shown when there is any. Same as `MediaBrowser.onDownloadButtonClick()`. |
| `uiState` | Page and media state, below. |
| `events` | One-shot moments, below. **Collect once**, from the screen. |

What was found survives a configuration change; the WebView doesn't belong to the ViewModel.
With `attach`, the browser detaches when `lifecycleOwner` is destroyed. For a fragment, pass
`viewLifecycleOwner`.

`uiState` and `events` always describe **the page being shown**: the one browser's, or the selected
tab's. Use `attach`/`createBrowser` **or** `tabs`, not both - two browsers claiming one screen's
state would each overwrite the other.

**`MediaBrowser`**: the handle `attach`/`createBrowser` return. Every method is main-thread only,
and after `detach()` the actions do nothing and return `false`.

| Member | Description |
|---|---|
| `webView: WebView` | The WebView it drives. |
| `isAttached: Boolean` | Whether it still drives it. |
| `canGoBack`, `canGoForward` | Navigation state. |
| `load(url): Boolean` | Opens an http(s) url; `false` for anything else (encode search text first). |
| `reload()`, `stopLoading()`, `goBack()`, `goForward()` | Return `false` when not possible or detached. `goBack()` returning `false` means "no page to go back to": close the browser. |
| `onDownloadButtonClick()` | As above. |
| `detach()` | Lets go of the WebView: your own clients are put back, the script bridge is removed, and a module-created WebView is destroyed. Safe to call more than once. |

**`BrowserUiState`**:

```kotlin
data class BrowserUiState(
    val url: String, val title: String, val progress: Int,
    val canGoBack: Boolean, val canGoForward: Boolean,
    val siteAccess: SiteAccess,
    val media: PageMediaState,
    val showDownloadButton: Boolean,
    val isPageVisible: Boolean,
) { val isLoading: Boolean }   // progress in 1..99

sealed interface PageMediaState {
    data object None                                        // nothing found or asked for
    data object Searching                                   // the user asked; still looking
    data class Found(val media: MediaModel, val isDescribing: Boolean)
}
```

- `showDownloadButton`: **your** floating button belongs on screen now. There is media, the site
  allows it, and no in-page button already sits on the media. Bind your button's visibility to it.
  "Already sits on the media" means a button that is actually drawn: one the script has put away
  because what it was on is gone does not hold your button back. That is what makes a page whose
  player the script cannot reach - a dailymotion video, whose player is in an iframe - show yours.
- `Found.isDescribing`: name, qualities or sizes are still arriving. What's shown can already be
  downloaded; update the sheet as the state changes.
- `isPageVisible`: the browser has **painted a page**. A WebView that hasn't draws a blank white
  rectangle - which is what a tab just opened, or a tab whose page is being put back, shows for as
  long as the page takes to arrive. Draw your own new-tab screen over the WebView while this is
  `false` and take it away when it turns `true`; otherwise your users see a white screen for a
  second or two and read it as a bug. It is **not** unset when the next page starts loading: the
  browser goes on showing the page it is leaving until the new one has something to put there, so
  it never hides a page that is perfectly visible.

**`BrowserEvent`**:

| Event | What the host does |
|---|---|
| `ShowMedia` | Open your download sheet and fill it from `uiState.media`. The user tapped your button or an in-page button. |
| `HideMedia` | Close the sheet: what was looked for couldn't be read. |
| `NothingFound` | Nothing downloadable turned up in time (25 s). Say so **if the sheet is still open**, and close it. |
| `BrowserCrashed` | Android killed the WebView's renderer (usually for memory). That WebView can't be used again: remove it and attach or create a new one. The app didn't crash. |

Buttons on the page: on most sites the module draws its own small download button on each video
or picture. Those taps arrive as `ShowMedia` too, so the host handles every tap the same way.

---

### 7.4 `BrowserTabs` — several pages at once

```kotlin
class BrowserTabs {
    val state: StateFlow<BrowserTabsUiState>       // the strip: every tab, and which is shown
    val activeBrowser: StateFlow<MediaBrowser?>    // the page on screen

    val incognitoPrivacy: IncognitoPrivacy          // what incognito can give on this device
    val hasIncognitoTabs: Boolean                   // any incognito tab open

    @MainThread fun open(url: String = ""): String?          // opens and shows it; null when full
    @MainThread fun openIncognito(url: String = ""): String?  // the same, incognito; see 7.5
    @MainThread fun openInBackground(url: String): String?   // "open in a new tab"
    @MainThread fun select(id: String): Boolean
    @MainThread fun close(id: String): Boolean
    @MainThread fun closeOthers(id: String)
    @MainThread fun closeAll()
    @MainThread fun closeIncognito(): Int                    // "close all incognito tabs"
    @MainThread fun restoreLastClosed(): String?             // undo close, with the page it was on
    @MainThread fun goBack(): Boolean
    @MainThread fun capturePreview(): Boolean                // a fresh picture of the page on screen
}
```

Get it from `browserViewModel.tabs(context, lifecycleOwner, homeUrl)`, once per screen. The **tabs**
live as long as the ViewModel; their **WebViews** are built with that context, belong to that
lifecycle owner and are given up when it is destroyed, each tab saving its page so the next screen
puts it back. Every method is main-thread only.

`homeUrl` is the page a tab opens on when nothing else says what it should show: `open()` with no
address, and the tab left behind when the last one is closed. Give it one - a tab with nothing in it
is no better than no tab at all. Without it those tabs are empty and your own new-tab screen is what
fills them.

| Member | Description |
|---|---|
| `activeBrowser` | The `MediaBrowser` of the tab on screen, `null` only before your first `open`. Add its `webView` to your container and **swap it whenever this changes** - that is the whole of showing a tab. It is a full `MediaBrowser`: `load`, `reload`, `goForward`, `canGoBack` all work on the selected tab. |
| `state` | What a tab strip draws, below. |
| `open(url)` | A new tab, shown. With no address it opens `homeUrl`, or an empty tab when you named none. Returns its id, or `null` when 16 are already open (`state.canOpenMore` says so in advance). |
| `openInBackground(url)` | A new tab beside the one on screen, without leaving it. It loads straight away. |
| `select(id)` / `close(id)` | Closing the shown tab shows the tab that opened it, else a neighbour. Closing the **last** tab leaves one on `homeUrl` in its place - a browser in use always has a tab. |
| `closeOthers(id)`, `closeAll()` | `closeAll` leaves one tab on `homeUrl`, as closing the last one always does. |
| `restoreLastClosed()` | Brings the last closed tab back with its page. The last five closes are kept. |
| `goBack()` | Back a page in the shown tab. A tab that a link opened and that has nowhere left to go **closes itself** and puts the page that opened it back - as a phone browser does - and still returns `true`. `false` means what it means for one browser: nothing left to go back to, so close the browser. |
| `capturePreview()` | Takes a fresh picture of the page on screen for its card. Call it **as your tab switcher opens**; otherwise a tab's picture is the one from when it was last left. |

**`BrowserTabsUiState`**:

```kotlin
data class BrowserTabsUiState(
    val tabs: List<BrowserTabUiState>, val activeId: String?,
    val canOpenMore: Boolean, val canRestoreClosed: Boolean,
) { val count: Int; val active: BrowserTabUiState? }

data class BrowserTabUiState(
    val id: String, val url: String, val title: String, val progress: Int,
    val favicon: Bitmap?, val preview: Bitmap?, val isActive: Boolean, val hasLivePage: Boolean,
) { val isLoading: Boolean; val label: String }   // label = title, or the address until it has one
```

**Cards for a tab switcher** (the grid a browser shows when you tap the tab count): `favicon` is
the site's own icon and `preview` is a **picture of the page**, so a card is `preview` under
`favicon` + `label` + a close cross - everything in `BrowserTabUiState`, nothing to capture
yourself.

```kotlin
tab.preview?.let { shot ->
    Image(shot.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
}                                   // ImageView: imageView.setImageBitmap(tab.preview)
```

- The picture is taken as a tab **leaves the screen** and before its page is **put away**, so every
  tab that has been drawn once has one. It is `null` until then - draw a placeholder.
- `capturePreview()` refreshes the one on screen; call it as the switcher opens.
- It is scaled to **320 px wide** (200 on a low-end device) in `RGB_565`, about a third of a
  megabyte a tab, and drawn into a software canvas. **Playing video comes out grey or black** -
  what a hardware surface is showing cannot be drawn this way, which is why every browser's own
  switcher has the same gap.
- The bitmaps belong to the module and are freed with the tab. Draw them; don't recycle them.

**What the module does for you, and what it costs:**

- **Each tab finds its own media.** A tab left loading keeps looking and is ready the moment you
  select it. Only the tab on screen reaches `uiState` and `events`, so a background tab never opens
  your download sheet over the page being read - and never pops it later either: what it found is
  simply in its state when you switch to it.
- **A tab does not always keep its WebView.** A renderer is tens of megabytes. Past **4 live pages**
  (2 on a low-end device, of 16 tabs in all) the least recently shown tab saves its page and gives
  its WebView up; selecting it builds one again and restores it. `hasLivePage` is `false` in the
  meantime, if you want to say so. `saveState` carries the history, not the scroll position, so a
  restored page comes back at the top.
- **A link that asks for a new window becomes a tab**, beside the one that opened it - `onCreateWindow`
  is answered by the module, and your own chrome client is not asked. A page that opens a window
  **without a tap** is refused: that is the popup blocker, and these sites need one.
- **A dead renderer rebuilds the tab on screen itself.** You still get `BrowserCrashed` so you can
  say what happened, but with tabs there is nothing to recreate.
- **There is always a tab once there has been one.** Closing the last leaves one on `homeUrl` -
  `activeBrowser` is `null` only before your first `open`, so the browser screen never has to draw
  a state with no page in it. A tab with no page to open has no address and nothing painted
  (`isPageVisible` is `false`), which is where your own new-tab screen goes.
- **Tabs are kept between runs.** They are written to a small file of the module's own as they
  change, and are back the next time your browser screen opens - after the app is closed, killed
  in the background, or the phone restarted. They go when the user closes them, when the app's
  data is cleared, or when the app is uninstalled. Nothing to call: it happens under
  `browserViewModel.tabs(...)`.
  What comes back is each tab's **page and name**, not its back/forward history or scroll position
  (`WebView.saveState` hands out a `Bundle`, which is not a thing to keep on disk between versions
  of an app), and not its card picture - the tab on screen is reloaded, the rest become an address
  until they are selected. Your `if (count == 0) open(home)` still works: by the time you can ask,
  the tabs are already there, so it only opens a tab on a first run.

> **Put the page in one container and swap the WebView inside it.** Keep a single view that lives
> as long as the screen and move the selected tab's `webView` into it; do **not** give each tab a
> view of its own. In Compose that means one `AndroidView { FrameLayout(it) }` with the swap in
> `update`, never `key(browser) { AndroidView(factory = { browser.webView }) }` - keyed on the
> browser, the whole node is torn down and built again on every switch, and the frame in between
> is the app's own toolbars drawn as white. Measured on a device: with the keyed version the
> address bar and tab strip went blank for about half a second on each new tab; with one container
> they never flicker at all.
>
> ```kotlin
> AndroidView(
>     modifier = Modifier.fillMaxSize(),
>     factory = { context -> FrameLayout(context) },
>     update = { container ->
>         val web = browser.webView
>         if (web.parent !== container) {
>             container.removeAllViews()
>             (web.parent as? ViewGroup)?.removeView(web)
>             container.addView(web, MATCH_PARENT, MATCH_PARENT)
>         }
>     },
> )
> ```

---

### 7.5 Incognito

```kotlin
// Ask first: the answer is the WebView's, not the SDK level's.
when (MediaDownloader.incognitoPrivacy) {
    IncognitoPrivacy.Separate  -> showIncognitoButton()
    IncognitoPrivacy.SharedJar -> showIncognitoButton(withWarning = true)  // or not at all
}

tabs.openIncognito()                       // a tab, on the home page
tabs.closeIncognito()                      // close them all; returns how many

// or, for a host driving one browser itself rather than using tabs:
val browser = browserViewModel.createBrowser(context, owner, incognito = true)
browserViewModel.endIncognito()            // ends it; the page goes with it
```

An incognito page browses in a WebView **profile** of its own, and `IncognitoPrivacy` says whether
this device can give it one:

| | `Separate` | `SharedJar` |
|---|---|---|
| Cookies, web storage, cache | Its own, invisible to ordinary browsing and the other way round | The one shared jar |
| Emptied when the last incognito page closes | Yes | Nothing of its own to empty |
| Kept out of the saved tabs | Yes | Yes |
| Session written to disk by the module | Never | Never |

`Separate` needs a recent WebView, not a recent Android - it is the WebView's own multi-profile
support, so an old or stripped WebView answers `SharedJar` on a new phone. **Ask before you offer
it**, and either say so in the UI or leave the button out: on `SharedJar`, a site signed in to in an
incognito page is signed in outside it too.

What incognito does **not** cover, on any device:

- **Downloads.** A file saved from an incognito page is a download like any other: it is in the
  downloads list and in the public Download folder, as it is in a desktop browser. Delete it with
  `MediaDownloader.delete(id, deleteFile = true)` if that is not what you want.
- **A WebView you have already used.** `attach(webView, owner, incognito = true)` can only put a
  profile on a WebView nothing has been done to yet; the platform refuses one that has already
  navigated or already run a script, and such a WebView goes on browsing in the ordinary profile.
  Hand over a fresh one, or use `createBrowser`, where the module makes it.
- **Your own storage.** The module writes nothing of an incognito session down; what your app
  records about what the user did is yours.

A link followed into a new tab from an incognito tab opens incognito too, and
`BrowserTabUiState.isIncognito` is how a tab strip draws them apart.

## 8. Recipes

### 8.1 Paste or share a link → pick a quality → download

```kotlin
lifecycleScope.launch {
    MediaDownloader.parse(sharedText)
        .onSuccess { media ->
            showSheet(media) { chosen: MediaQualityModel, renamed: String? ->
                lifecycleScope.launch {
                    MediaDownloader.download(media, chosen, fileName = renamed)
                        .onSuccess { id -> watchProgress(id) }
                        .onFailure { toast(it.message ?: "Could not start") }
                }
            }
        }
        .onFailure { error ->
            when (error) {
                is MediaParseException.SiteBlocked -> toast("Downloads aren't allowed from this site")
                else -> openInBrowser(sharedText)          // let the browser scan the page
            }
        }
}
```

Show `quality.label` plus the size (`~` prefix when it's an estimate for a stream), and
`media.title` / `media.thumbnailUrl` in the header.

### 8.2 A browser screen

```kotlin
class BrowserFragment : Fragment(R.layout.fragment_browser) {
    private val browserViewModel: BrowserViewModel by viewModels { BrowserViewModel.Factory }
    private var browser: MediaBrowser? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        browser = browserViewModel.attach(
            webView = binding.webView,
            lifecycleOwner = viewLifecycleOwner,
            webViewClient = object : WebViewClient() {        // your own callbacks, forwarded
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    history.record(url, view.title)
                }
            },
        )
        browser?.load("https://www.dailymotion.com")

        binding.downloadFab.setOnClickListener { browser?.onDownloadButtonClick() }

        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    browserViewModel.uiState.collect { state ->
                        binding.address.setText(state.url)
                        binding.progress.isVisible = state.isLoading
                        binding.downloadFab.isVisible = state.showDownloadButton
                    }
                }
                launch {
                    browserViewModel.events.collect { event ->
                        when (event) {
                            BrowserEvent.ShowMedia -> openSheet(browserViewModel.uiState)   // render PageMediaState
                            BrowserEvent.HideMedia -> closeSheet()
                            BrowserEvent.NothingFound -> if (sheetIsOpen) { toast("Nothing to download here"); closeSheet() }
                            BrowserEvent.BrowserCrashed -> requireActivity().recreate()
                        }
                    }
                }
            }
        }
    }

    fun onBackPressed() { if (browser?.goBack() != true) closeBrowser() }
}
```

Typed text is not a url. Build a search url with the text **URL-encoded**
(`URLEncoder.encode(text, "UTF-8")`); `load` refuses anything with spaces.

The same screen with tabs - the module builds the WebViews, so the container is emptied and filled
as the selection changes, and everything else stays exactly as it is above:

```kotlin
private val tabs by lazy { browserViewModel.tabs(requireContext(), viewLifecycleOwner) }

override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    if (tabs.state.value.count == 0) tabs.open("https://www.dailymotion.com")

    viewLifecycleOwner.lifecycleScope.launch {
        repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                tabs.activeBrowser.collect { browser ->
                    binding.pageContainer.removeAllViews()
                    browser?.webView?.let { web ->
                        (web.parent as? ViewGroup)?.removeView(web)
                        binding.pageContainer.addView(web)
                    }
                }
            }
            launch { tabs.state.collect { strip.submitList(it.tabs) } }
        }
    }
    strip.onTabClick = tabs::select
    strip.onCloseClick = { tabs.close(it) }
    binding.newTab.setOnClickListener { tabs.open() }
}

fun onBackPressed() { if (!tabs.goBack()) closeBrowser() }
```

### 8.3 A progress list

```kotlin
MediaDownloader.observeDownloads()
    .map { all -> all.filter { it.state != DownloadState.Completed } }
    .collect { rows -> adapter.submitList(rows) }

// row actions
fun onPlayPause(row: DownloadModel) = lifecycleScope.launch {
    val result = if (row.state.isActive) MediaDownloader.pause(row.id) else MediaDownloader.resume(row.id)
    result.onFailure { toast(it.message.orEmpty()) }
}
fun onDelete(row: DownloadModel) = lifecycleScope.launch { MediaDownloader.delete(row.id) }
```

Render `row.progressPercent` (indeterminate when `null`), `row.downloadedBytes / row.totalBytes`,
and the state. The module retries by itself: a `WaitingForNetwork` row continues when the
connection is back.

### 8.4 Following one download (a progress sheet)

```kotlin
lifecycleScope.launch {
    MediaDownloader.observeDownload(id).filterNotNull().collectLatest { d ->
        when (d.state) {
            DownloadState.Completed -> showDone(d.filePath)
            DownloadState.Failed -> showFailed()
            DownloadState.WaitingForNetwork -> showNoInternet()
            else -> showProgress(d.progressPercent, d.downloadedBytes, d.totalBytes)
        }
    }
}
```

### 8.5 Handling a notification tap

The notification opens `notificationActivity` (or the launcher) with the download's id:

```kotlin
override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); handle(intent) }
override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

private fun handle(intent: Intent?) {
    val id = intent?.getLongExtra(MediaDownloader.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
    if (id == -1L) return
    intent?.removeExtra(MediaDownloader.EXTRA_DOWNLOAD_ID)          // not handled twice on rotation
    lifecycleScope.launch {
        val download = MediaDownloader.observeDownload(id).first() ?: return@launch
        if (download.state == DownloadState.Completed) openFile(download.filePath) else openProgressTab()
    }
}
```

The intent uses `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_SINGLE_TOP`, so a running activity gets
`onNewIntent`.

### 8.6 Showing a download button only where it's allowed

```kotlin
if (MediaDownloader.isAllowed(copiedText)) showCopiedLinkPrompt(copiedText)
```

### 8.7 Your own media (e.g. an in-app Shorts feed)

```kotlin
MediaDownloader.download(
    DownloadRequest(
        mediaUrl = short.videoUrl,
        type = MediaType.Video,
        title = short.title,
        sourceUrl = short.videoUrl,
        siteFolder = "Other",          // saved in Download/<root>/Websites/Other/
    ),
)
```

### 8.8 Carrying downloads over from an older app version

Add each unfinished old download **paused**, so nothing starts using data unasked (old signed
links may also have expired):

```kotlin
MediaDownloader.download(
    DownloadRequest(mediaUrl = old.url, type = MediaType.Video, title = old.title,
                    sourceUrl = old.page, startPaused = true),
)
```

The user resumes them from the progress list.

### 8.9 Supplying the X/Twitter key without committing it

`local.properties` (git-ignored):

```properties
tweeload.apiKey=YOUR_KEY
```

App `build.gradle.kts`:

```kotlin
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}
android {
    buildFeatures { buildConfig = true }
    defaultConfig {
        buildConfigField("String", "TWEELOAD_API_KEY", "\"${localProps.getProperty("tweeload.apiKey", "")}\"")
    }
}
```

Then `twitterApiKey = BuildConfig.TWEELOAD_API_KEY.ifBlank { null }`.

### 8.10 Analytics from outside the module

```kotlin
val last = mutableMapOf<Long, DownloadState>()
MediaDownloader.observeDownloads().collect { all ->
    all.forEach { d ->
        val before = last.put(d.id, d.state)
        if (before != null && before != d.state) when (d.state) {
            DownloadState.Completed -> analytics.log("download_completed")
            DownloadState.Failed -> analytics.log("download_failed")
            else -> Unit
        }
    }
}
```

Run it from an application-scoped coroutine on `Dispatchers.IO`.

---

## 9. Behaviour the host should know

### 9.1 Where files go

```
Download/<downloadFolderName>/Websites/<site folder>/<name>.<ext>
```

- **Site folder** from the page's host: `TikTok`, `Facebook`, `Twitter X`, `Instagram`,
  `Daily Motion`, `Threads`; any other site → `Website`; or `DownloadRequest.siteFolder`.
- **Name** from `fileName` or the title: made safe, cut to 50 characters, and made unique
  (`name (1).mp4`).
- **Extension** from the file's first bytes (a `.png` link that serves a JPEG is saved `.jpg`).
- A file is written under a hidden temporary name next to its final place and **renamed when
  complete**, so galleries never list a half file. It is then announced to the media scanner, so
  galleries and players list it.
- Scratch parts live in the app's private `files/media_downloader/<id>/` and are deleted when the
  download completes or is deleted.

### 9.2 Notifications

- Channel `media_downloader_downloads`, named "Downloads", low importance (silent).
- Running: progress (or "Preparing download…"). Afterwards: "Download complete", "Download
  failed", "This video is private or no longer available", or "Waiting for a connection". A tap
  opens the host (§8.5).
- "This video is private or no longer available" is shown instead of "Download failed" when the
  media was never there to take - the site answered with a page or a placeholder picture, or
  refused the request (any 4xx but 408 and 429). Those **fail at once**, without the four further
  attempts a retryable failure gets, because asking again is told the same thing.
- Without notification permission nothing is shown and downloads still run.
- Texts are resources the host can override (§10).

### 9.3 Site policy

- **Blocked by default:** YouTube (its pages and player hosts such as `googlevideo.com`) and a
  built-in list of adult sites (including numbered mirrors and adult words in the domain). Each
  category is lifted by its own switch, `allowYouTube` / `allowAdultSites`, and by nothing else.
- **Blocked, always:** `extraBlockedHosts`.
- A blocked site gets no page script, no sniffing, no button, no parse, and no download, whatever
  the path (paste, share, browser, or a direct `download` call with a blocked page, media or sound
  url). One switch changes all of those paths at once.
- **An allowed category counts as supported** in strict mode, so `allowYouTube = true` works there
  too. Other unlisted sites still need open mode.
- What an allowed site gets is detection, not a site parser: the module has no YouTube or adult-site
  scrapers, so those sites work through the browser (page scripts and request sniffing), and a
  pasted link fails with `LinkNotRecognised`. YouTube serves most of its video through its own
  streaming protocol rather than plain files, so expect few YouTube videos to be downloadable even
  when allowed.
- **Strict mode** (`strictSupportedSitesOnly = true`): downloads are offered only on the supported
  list: about 100 sites, including Facebook, Instagram, X, TikTok, Threads, Pinterest, LinkedIn,
  Reddit, Tumblr, Dailymotion, Vimeo, Rumble, Odysee, Bitchute, Twitch, TED, IMDb, Streamable,
  archive.org, Imgur, Giphy, Pexels, 9GAG, major news, sports and education sites. The exact list
  is `Constants.Hosts.SUPPORTED`. Other sites still **browse** normally; they just get no button.
- **Open mode** (`false`): any non-blocked site where media is found.
- Hosts are matched as hosts, never substrings: `x.com` is X, `sex.com` is not.
- A link that carries a blocked site inside it (e.g. `…?ref=https://<blocked site>/…`) is blocked too.

### 9.4 Downloads in the background

- One WorkManager job per download, constrained to a network connection. **Nothing to configure**
  if the host uses WorkManager's default setup.
- Lost connection → `WaitingForNetwork`, then continues as soon as it's back, and the
  notification says "Waiting for a connection" rather than disappearing. Started while already
  offline, it says the same thing straight away instead of showing nothing until the connection
  returns. Either way the module clears it the moment the download runs.
- Other failures are retried with a growing pause; after 5 the download is `Failed` and can be
  resumed by the user. **Media that was never there to take is not retried at all** - a body that
  is a page or a placeholder picture, or a refusal from the server (any 4xx but 408 and 429) -
  because asking again is told the same thing. Those come back as `isMediaGone` (§5.5).
- Streams: the best encode of a master playlist, separate sound merged, byte-range and AES-128
  streams supported, remuxed into MP4. SAMPLE-AES/DRM streams fail at once with a clear message.
- Resume picks up from the bytes/parts already on disk, including after the app was killed or the
  phone restarted.
- If the app is force-stopped, Android cancels its jobs; the download continues at the next launch.

### 9.5 WorkManager and custom factories

If the host sets its own `Configuration.Provider` with a custom `WorkerFactory`, that factory must
**return `null` for worker classes it doesn't know**, so WorkManager builds the module's
`DownloadWorker` itself. Alternatively use `DelegatingWorkerFactory`. A factory that answers for
every class name breaks downloads.

### 9.6 Instagram needs a session (and so, increasingly, do others)

As of **October 2026** Instagram answers a signed-out request with a page that has no media in it
at all: no `video_versions`, an embed page whose `contextJSON` is `null`, and its api answers
`401 {"require_login":true}`. The post's title and cover are still there, the video is not. So a
pasted `instagram.com/reel/…` or `/p/…` link cannot be read by anyone who is not signed in, and
that is the site's decision, not a fault in the module.

**Signed-out links do still work, through somebody else's service.** One of the readers raced for
Facebook, TikTok and Instagram is a third-party resolver (getindevice.com), which reads a post as
an account of its own and answers for a stranger. Live in October 2026 it reads the reel, the same
post as `/p/`, and a Threads photograph, signed out, in about two seconds. **Do not plan on it:**
it is not ours, it has no promises attached, and it has already been rebuilt under this module once
(its old api went when the site stopped being WordPress, and every Instagram link quietly failed
until it was rewritten). When it goes again, a signed-in user is the only path left - which is why
the rest of this section matters.

What the module does about it:

- **Every** Instagram reader - the page, the embed page, the api, and the signed-in reader - now
  asks with whatever session there is, and the api is asked as Instagram's own web client asks
  (`X-IG-App-ID`, and the csrf token echoed back out of the cookie it came in). Signed in, a `/p/`
  photo post is readable again; it had no working reader at all before.
- A `/p/` post, which only the api ever read, is also given the resolver, so a photo post is read
  signed out as well as signed in.
- When nothing was read **and there is no session**, the failure is
  `MediaNotFound(needsSignIn = true)` instead of a plain not-found (§6.1), so the host can say
  "sign in" rather than "nothing here". **Unless the post is gone:** the resolver reads a site as
  an account that is signed in, so a post it cannot find is one no session would have shown, and
  the failure is then the plain not-found. It only knows about half the time - the service answers
  the same dead link either by naming it as missing or by timing out - so a deleted Instagram post
  does still ask for a sign-in sometimes. That is why the message names both: signing in is what
  the user can do, and it is not a promise the post is there. The resolver can also simply be
  unreachable - its api has changed shape under this module twice, and once put a bot check in
  front of itself - which is not the same as it saying a post is gone, and is written to the log
  as a warning, because the failure a host sees is identical either way.
- An Instagram post read through the resolver arrives with **no title** - the service does not send
  one. The file is still named `Instagram_<millis>`; a list that shows titles will show a blank, so
  give it a fallback of your own if that matters.
- The readers are **ranked, not raced**: the one using the user's session wins whenever it answers,
  and the others wait about a second and a half for it before their answer is taken. So a parse
  costs roughly the slowest reader that matters and not the slowest reader there is - a `/p/` post
  that took 13.9s while a slow Instagram page was awaited now answers in about two. A post only the
  signed-in user can see is still waited for however long it takes, since nothing else can read it.

**What a host should do:** let the user sign in to Instagram once in `MediaBrowser`. The session is
the WebView's own, app-wide and lasting, so from then on pasted links are read too - nothing to
store and nothing to ask for. `MediaBrowser` also still finds the video by watching what the page
fetches, which is the other way through.

**`instagramCookie` is the fallback, and it is a credential.** A host that wants links to work for
a user who has not signed in may supply one Instagram `Cookie` header, which is used only when the
browser holds no Instagram session, and only for `instagram.com`. Before you do:

- It is **a session, not an api key**: it is enough to act as the account it came from. Put it in
  `local.properties` → `BuildConfig` like the X key (§8.9); never in source, never in a public repo,
  and remember that anyone who can read your APK can read it too.
- It **expires** - at a sign-out, a password change, or on Instagram's own schedule - and when it
  does, every link starts failing again, silently. Expect to replace it.
- Instagram may **lock an account** it sees used from many devices and addresses at once, and
  sharing a session is against its terms. One account standing in for a user base is the case it
  locks. Sending one is the host app's decision and the host app's responsibility; the module ships
  no session of its own and never will.

A fresh account used for nothing else, replaced when it stops working, is the shape that is
survivable. The user's own sign-in is the shape that works.

### 9.7 The third-party backup

One reader in this module is not this module's: a resolver at getindevice.com, which reads a post
as an account of its own. It is asked for **Facebook** (video and share links), **TikTok**,
**Instagram** and **Threads**, **X/Twitter**, **LinkedIn** and **Pinterest**. It cannot read
Dailymotion or IMDb, and it is never told about an adult site.

**It is a backup, not a peer.** Its request goes out at the same time as this module's own readers,
so it costs no waiting, and its answer is taken only when every reader of ours came back empty -
or when ours have had 1.5s to answer and have not, so one stalled site cannot hold a parse for the
whole 60s request timeout. A reader of ours always wins when it can answer at all, because it
answers better: the resolver gives an Instagram post no title, and it is somebody else's service.

Where it earns its place: Instagram signed out (§9.6), an Instagram `/p/` photo post, and an X link
in an app that set no `twitterApiKey`.

What to expect of it, and to design for:

- **It can vanish without warning.** Its api was rebuilt once already and every Instagram link
  failed quietly until this module was changed. Treat a site whose only reader is the backup - X
  with no key - as a site that may stop working.
- **A link the site itself will not resolve can come back as somebody else's media.** Facebook
  answers a video id it does not have with the Watch feed rather than a `404`, and the resolver
  reads whatever that feed is showing. This module refuses an answer whose title is the site's own
  name or its sign-up line, which catches what was measured, but it is a string test and not a
  proof. A download that is plainly not what was asked for is this, and `MediaBrowser` reading the
  page is the way around it.
- **Its sizes and titles are thinner.** Sizes are measured here rather than taken from it, so what
  is shown is right either way; titles may be missing.

### 9.8 Threads, memory and crashes

- No module call blocks the main thread; `initialize` and the ViewModel factories do no disk or
  network work there.
- Failures inside background work are logged under the tag `MediaDownloader`, never thrown into
  the host.
- Page and api responses are streamed and capped. Titles, urls and headers coming from pages are
  length-limited. On memory pressure (`onTrimMemory`) cached page scripts are released.
- A killed WebView renderer is reported as `BrowserEvent.BrowserCrashed` instead of crashing the app.
  With tabs the module also builds the shown tab a new WebView and reopens the page it was on; the
  tabs in the background keep their address and come back when they are selected.
- Tabs keep at most four live WebViews (two on a low-end device) however many are open, so a strip
  of sixteen costs four renderers, not sixteen.

---

## 10. Customizing

| What | How |
|---|---|
| Strict/open mode, extra blocked hosts, allowing YouTube or adult sites, X key, folder name, notification icon, performance, notification target | `MediaDownloaderConfig` (§3.1) |
| Per-download folder | `DownloadRequest.siteFolder` / `download(…, siteFolder = …)` |
| Notification texts | Override these string resources in the host's `res/values*/strings.xml` (same names win, and translations work): `media_downloader_channel_name`, `media_downloader_channel_description`, `media_downloader_downloading`, `media_downloader_preparing`, `media_downloader_waiting_for_network`, `media_downloader_completed`, `media_downloader_failed`, `media_downloader_progress` (`%1$s of %2$s`), `media_downloader_untitled` |
| Your own floating button | Bind to `BrowserUiState.showDownloadButton`, call `onDownloadButtonClick()` |
| Your own WebView callbacks | Pass them to `attach`/`createBrowser`; they receive every callback |

Not customizable at runtime: the built-in block list itself (only lifted per category by the two
switches, or extended with `extraBlockedHosts`), and the supported list (change
`Constants.Hosts.SUPPORTED` in the module).

---

## 11. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| Crash: `IllegalArgumentException: unexpected hostname: …` in `okhttp3.Dns$Request` | The device's proxy is a name, not a host - some carriers write `Airtel ` or `Jio 4G` into the APN's proxy field and Android hands it to every http client in the app. OkHttp refuses a host with whitespace by **throwing from its own thread**, so it is a crash rather than a failed request. | The module's own clients already drop such a proxy and go direct. Give **your** OkHttp clients (Retrofit, Coil, anything else) the same guard: wrap `ProxySelector.getDefault()`, leave out any proxy whose host has whitespace in it, and fall back to `Proxy.NO_PROXY`. |
| Crash: `AssertionError: At least one stream configuration for IMPLEMENTATION_DEFINED must exist`, under `org.chromium.media.VideoCaptureFactory` | The phone's camera firmware answers badly when any app asks what its cameras can do, and a page in a WebView asked. The throw happens inside Chromium, on its own thread, so it is a crash and not a failed script. | The module's browser now tells every page it has no camera or microphone, which stops the ask. If you show pages in **your own** WebView too, do the same there, or expect this on those devices. |
| The downloads list is empty after upgrading the library | A library version whose database schema changed **starts the table again** rather than migrating it, so the list is the one thing an upgrade can cost. The files are not lost: a finished download was published to the gallery when it finished. | Nothing to do. If your users would miss the list, read it with `observeDownloads()` before you upgrade and keep what you need yourself. |
| Crash: `SQLiteFullException: database or disk is full` inside `androidx.work.impl` | The device has no space left, and **WorkManager's own** database cannot commit. It happens on WorkManager's thread, in its own rescheduling, which no library on top of it can catch. | Not fixable from here or from this module. The module's own database and streams survive a full disk - a read ends the stream, a write answers with a `Result` - and `storageRefusalOrNull()` already refuses a download before it starts when the folder cannot be written to. Surface that to the user so the disk is cleared. |
| `MediaDownloaderNotInitializedException` | A call before `initialize` | Call `initialize` in `Application.onCreate` (not an Activity) |
| Downloads never start after a reboot | `initialize` not in `Application.onCreate`; the worker fails with that message in logcat | Move it there |
| Downloads fail on Android 10 | No `requestLegacyExternalStorage`, or storage permission refused. `download` now says which, in `StorageNotWritable.refusal` | §2.2, §2.3, §6.2 |
| No notifications | `POST_NOTIFICATIONS` not granted (Android 13+) | Ask for it; downloads run regardless |
| Notification tap opens the splash and the id is lost | Launcher is a splash screen | Set `notificationActivity` |
| X links fail, or read worse than the rest | No `twitterApiKey`: the link is left to the third-party backup, which answers for some posts and not others | Set the key (§8.9); the backup is a safety net, not the reader |
| An Instagram link fails, then the same link works a minute later | Instagram answers a signed-out read and then refuses the next few from the same address. Measured on one reel: five refusals in eight tries, and an hour later one in twelve - the rate is whatever Instagram feels like. The module now reads twice before calling a post unreadable (`Instagram.READ_ATTEMPTS`), which costs nothing when the first read works | Nothing to do. If it matters that it never fails, let the user sign in once in `MediaBrowser`; a session is read first and is not rate-limited this way |
| Every Instagram link fails, the post is plainly there | Instagram shows a signed-out request no media at all, so there is nothing to read - and the third-party resolver that answers for a stranger has stopped answering too. The failure says so: `MediaNotFound.needsSignIn` is `true` | Let the user sign in to Instagram once in `MediaBrowser` - the session is the WebView's own and is used for pasted links too. §9.6 |
| A site shows no button | Unsupported in strict mode, blocked, or the video hasn't started. Some players only request their file on play | Check `siteAccess(url)`; press play |
| My `WebViewClient` stopped getting callbacks | Set on the WebView after `attach` | Pass it to `attach` instead |
| Typed search does nothing in the browser | Text with spaces passed to `load` | URL-encode it into a search url (§8.2) |
| Downloads built by the wrong worker / crash in a factory | A custom `WorkerFactory` answering every class | §9.5 |
| A signed-out Instagram or Facebook link is read, but slowly the first time | The third-party resolver that answers for a signed-out reader sits behind a bot check that refuses every http client, so the call is made from a `WebView` instead. The first one builds the engine and loads a page; later ones reuse it, and it is given up when the app is asked for memory back | Nothing to do. It only happens on the fallback path - when the site's own readers answered, no engine is built at all |
| Logs | Failures the module cannot return are logged under tag `MediaDownloader` | `adb logcat -s MediaDownloader` |
| I cannot tell which url a download is actually fetching | Every url the module offers or fetches can be printed, but only in a **debuggable** build and only when asked - a media url is minted for whoever asked and often carries that request's session or a signature for it | In your debug build: `adb shell setprop log.tag.MediaDownloader DEBUG`, then `adb logcat -s MediaDownloader`. A release build of your app prints nothing whatever is set. §11.1 |


### 11.1 Printing every media url

In a **debuggable** build of your app, `adb shell setprop log.tag.MediaDownloader DEBUG` makes the
module write, under tag `MediaDownloader`, every url it offers and every url it fetches. Three
lines say it, and which one it is matters:

```
Parsed: "<title>" - 4 downloadable, behind <the link>      the parser read a link
  [1/4] 720p Video (1534480 bytes) <url>                   one offered quality
      sound for [1] <url>                                  its sound, when that is a second file
Found on the page: "<title>" - 1 downloadable, behind <url> the browser found media on a page
Fetching #12 "<title>" 720p <url>                          what a download is really pulling
```

`Fetching` is not always one of the urls above it. A playlist entry is queued with no url at all
and reads its own page when its turn comes, and a row paused for a day resumes on the url it was
given - so `Parsed` tells you what a site offered and `Fetching` tells you what went out.

**Two gates, and your release build cannot open the first one:**

1. the app is debuggable - `ApplicationInfo.FLAG_DEBUGGABLE`, read once in `initialize`. A release
   build of your app prints nothing, whatever anyone sets, on any device;
2. and the property above is set.

Both, deliberately. These urls carry sessions and signatures, so the property on its own would
leave a shipped app one `adb` command away from writing a user's session into a log every app with
log access can read. With the first gate shut nothing reaches the second, so leaving the calls in
release code costs nothing - there is no `BuildConfig.DEBUG` of yours for a library to read, which
is why it is the app's own flag that decides.

They are also long enough that logcat keeps only the first part of an over-long line, which is why
a quality and its sound are on separate lines. The property is not kept over a reboot, and
`adb shell setprop log.tag.MediaDownloader INFO` ends it sooner.

---

## 12. Public API at a glance

Everything a host can reference. Anything not listed here is `internal` to the module.

**`com.markhoor.mediadownloader`**
- `object MediaDownloader`
  - `EXTRA_DOWNLOAD_ID`, `isInitialized`, `initialize(context, config)`
  - Links: `siteAccess(url)`, `isAllowed(url)`, `parse(text)`
  - Downloads: `download(request)`, `download(media, quality, fileName?, siteFolder?)`,
    `observeDownloads()`, `observeDownload(id)`, `pause(id)`, `resume(id)`, `delete(id, deleteFile)`
- `data class MediaDownloaderConfig`
- `interface MediaSource` — a reader the host app brings for links this module does not read
- `enum class PerformanceMode { Auto, Standard, LowEnd }`

**`com.markhoor.mediadownloader.domain.models`**
- `MediaModel`, `MediaQualityModel`, `enum MediaType`
- `MediaCollectionModel`, `MediaCollectionItem`, `sealed ParsedLink`, `CollectionProgress`
- `read`, `downloadCollection`, `pauseCollection`, `resumeCollection`, `collectionProgress`
- `interface MediaCollectionSource` — a supplied reader that also reads playlists
- `DownloadRequest` (+ `DownloadRequest.of`), `DownloadModel`, `enum DownloadState`
- `enum SiteAccess`
- `sealed MediaParseException`: `SiteBlocked`, `SiteUnsupported`, `LinkNotRecognised`, `MediaNotFound` (+ `needsSignIn`)
- `sealed DownloadException`: `SiteBlocked`, `InvalidMediaUrl`, `NotFound`, `InvalidState`, `StorageNotWritable`, `SchedulerUnavailable`
- `enum StorageRefusal`: `PermissionNotGranted`, `LegacyStorageDisabled`, `StorageUnavailable`
- `MediaDownloaderNotInitializedException`

**`com.markhoor.mediadownloader.presentation.linkparse`**
- `LinkParseViewModel` (`Factory`, `uiState`, `parse`, `reset`)
- `sealed LinkParseUiState`: `Idle`, `Loading`, `Success`, `Failure`

**`com.markhoor.mediadownloader.presentation.downloads`**
- `DownloadsViewModel` (`Factory`, `uiState`, `events`, `download`, `pause`, `resume`, `delete`)
- `sealed DownloadsUiState`: `Loading`, `Content`
- `sealed DownloadsEvent`: `Started`, `NotStarted`, `ActionFailed`

**`com.markhoor.mediadownloader.presentation.browser`**
- `BrowserViewModel` (`Factory`, `uiState`, `events`, `attach`, `createBrowser`, `tabs`,
  `onDownloadButtonClick`)
- `MediaBrowser` (`webView`, `isAttached`, `canGoBack`, `canGoForward`, `load`, `reload`,
  `stopLoading`, `goBack`, `goForward`, `onDownloadButtonClick`, `detach`)
- `BrowserTabs` (`state`, `activeBrowser`, `open`, `openInBackground`, `select`, `close`,
  `closeOthers`, `closeAll`, `restoreLastClosed`, `goBack`, `capturePreview`)
- `BrowserUiState`, `sealed PageMediaState`: `None`, `Searching`, `Found`
- `BrowserTabsUiState`, `BrowserTabUiState`
- `sealed BrowserEvent`: `ShowMedia`, `HideMedia`, `NothingFound`, `BrowserCrashed`

**Resources:** the `media_downloader_*` strings (§10).
**Manifest:** permissions and the foreground service type (§2.2), merged automatically.
