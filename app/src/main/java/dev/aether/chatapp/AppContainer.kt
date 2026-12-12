package dev.aether.chatapp

import android.app.Application
import android.content.Context
import androidx.room.Room
import dev.aether.chatapp.core.agent.AttachmentStore
import dev.aether.chatapp.core.agent.SearxSearch
import dev.aether.chatapp.core.agent.WebSearch
import dev.aether.chatapp.core.agent.IsolatedScriptRunner
import dev.aether.chatapp.core.data.AppDatabase
import dev.aether.chatapp.core.data.AppSettingsStore
import dev.aether.chatapp.core.data.ConversationRepository
import dev.aether.chatapp.core.data.MIGRATION_1_2
import dev.aether.chatapp.core.data.MIGRATION_2_3
import dev.aether.chatapp.core.data.MIGRATION_3_4
import dev.aether.chatapp.core.data.MIGRATION_4_5
import dev.aether.chatapp.core.data.MIGRATION_5_6
import dev.aether.chatapp.core.data.DownloadRepository
import dev.aether.chatapp.core.data.ExpertRepository
import dev.aether.chatapp.core.data.ModelRepository
import dev.aether.chatapp.core.data.TokenStore
import android.app.ActivityManager
import dev.aether.chatapp.core.duplex.AarDuplex
import dev.aether.chatapp.core.duplex.DuplexFiles
import dev.aether.chatapp.core.duplex.AudioRoute
import dev.aether.chatapp.core.duplex.DuplexHost
import dev.aether.chatapp.core.duplex.TalkHistory
import dev.aether.chatapp.core.engine.EngineHost
import dev.aether.chatapp.core.models.catalog.Catalog
import dev.aether.chatapp.core.models.catalog.CatalogModel
import dev.aether.chatapp.core.models.download.Downloader
import dev.aether.chatapp.core.models.hf.HuggingFaceClient
import java.io.File
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.Dns
import okhttp3.OkHttpClient

/** Process-wide objects. The engine session outlives screens and rotation. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun availableMemory(): Long = ActivityManager.MemoryInfo()
        .also { appContext.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        .availMem

    val engine = EngineHost(appContext.filesDir, availableMemory = ::availableMemory)
    val database: AppDatabase = Room.databaseBuilder(appContext, AppDatabase::class.java, "aether.db")
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
        .build()
    val tokenStore = TokenStore(appContext)
    val appSettings = AppSettingsStore(appContext)

    // Prefer IPv4: some mobile networks (including this test phone) have a
    // broken IPv6 route to Hugging Face's CDN, and OkHttp would spend its
    // connect timeout on IPv6 before trying IPv4. On IPv6-only networks the
    // list holds IPv6 anyway.
    private val dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).sortedBy { it.address.size }
    }

    val http: OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    val downloadHttp: OkHttpClient = OkHttpClient.Builder()
        .dns(dns)
        .connectTimeout(15, TimeUnit.SECONDS)
        // A long download may run for minutes, but a stalled socket fails
        // the worker after a minute instead of hanging forever.
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val hf = HuggingFaceClient(http, token = { tokenStore.current() })
    val downloader = Downloader(downloadHttp)

    /** The expert packs and predictors of mixture-of-experts models (docs/moe.md X2). */
    val experts = ExpertRepository(appContext, database.models())
    val models = ModelRepository(appContext, database.models(), engine, experts) { repo, file ->
        catalog.firstOrNull { it.repo == repo && it.file == file }?.name
    }
    val downloads = DownloadRepository(appContext, database.downloads(), appSettings)
    val conversations = ConversationRepository(
        database.conversations(),
        database.messages(),
        database.settings(),
    )
    val attachments = AttachmentStore(File(appContext.filesDir, "agent"))
    // The Tavily key comes from BuildConfig (local.properties), WebSearch's default.
    val webSearch = WebSearch(
        http,
        fallback =SearxSearch(http, directoryUrl = "https://searx.space/data/instances.json"),
    )
    val scripts = IsolatedScriptRunner(appContext)

    val catalog: List<CatalogModel> by lazy { Catalog.load(appContext) }

    /** The Talk files (M6): imported into filesDir/duplex/, a folder ModelScanner never reads. */
    val duplexFiles: DuplexFiles = DuplexFiles(
        dir = File(appContext.filesDir, "duplex"),
        adbDir = {
            if (appSettings.talkAdbFolder.first()) appContext.getExternalFilesDir(null)?.let { File(it, "duplex") } else null
        },
        licenseAccepted = { appSettings.duplexLicenseAcceptedAt.first() != null },
        // An import or a delete closes a talk on the files first.
        beforeChange = { duplexHost.close() },
    )

    /** The one owner of a duplex conversation; it reserves [engine] while a talk is open. */
    val duplexHost: DuplexHost = DuplexHost(
        engine = engine,
        files = { duplexFiles.check() },
        opener = AarDuplex.opener(appContext.filesDir.path),
        availableMemory = ::availableMemory,
    )

    /** The phone's headphones, for Talk's Start and its guard (6.5). */
    val audioRoute: AudioRoute by lazy { AudioRoute(appContext) }

    /** Past talks (Room v4) and their recordings in filesDir/talks/. */
    val talkHistory = TalkHistory(database.talks(), File(appContext.filesDir, "talks"))

    init {
        scope.launch {
            tokenStore.load()
            // Older builds kept the Tavily key in DataStore; it now comes
            // from local.properties through BuildConfig.
            runCatching { tokenStore.removeStoredKey("tavily_api_key") }
        }
        scope.launch {
            if (appSettings.backendsRules.first() < ModelRepository.BACKENDS_RULE_VERSION) {
                models.reparseBackends()
                appSettings.setBackendsRules(ModelRepository.BACKENDS_RULE_VERSION)
            }
            models.refresh()
            experts.watch()
        }
    }
}

class AetherChatApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default,
    )
    private var idleUnload: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        // The code sandbox is an isolated process with no permissions. It
        // must not open the database, read settings, scan models or start
        // the reply service.
        if (android.os.Process.isIsolated()) return
        // Build the container (database, token load, a first model scan) now,
        // not on the first screen's main thread.
        val container = container
        // A reply keeps going when the user leaves the app (the service
        // holds the process out of the cached-app freezer).
        dev.aether.chatapp.core.engine.ReplyService.watch(
            this,
            container.engine,
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main),
        )
        // A talk is held in the foreground by its own service (microphone type).
        val main = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
        dev.aether.chatapp.core.duplex.TalkService.watch(this, container.duplexHost, main)
        // Unplugged headphones or a lost audio focus end a talk; every talk is kept.
        dev.aether.chatapp.core.duplex.TalkGuard.watch(this, container.duplexHost, container.audioRoute, main)
        container.talkHistory.watch(container.duplexHost, scope)
        if (BuildConfig.DEBUG) {
            main.launch { container.appSettings.talkBluetooth.collect { container.audioRoute.allowBluetooth = it } }
        }
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                    idleUnload?.cancel()
                    idleUnload = null
                    // Android holds background downloads back (heat, its
                    // foreground-service time limit); in the foreground they
                    // may run, so start them now instead of after the backoff.
                    scope.launch { runCatching { container.downloads.restartStalled() } }
                }

                override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                    idleUnload = scope.launch {
                        kotlinx.coroutines.delay(10 * 60_000L)
                        container.engine.unload()
                    }
                }
            },
        )
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The code sandbox's isolated process has no container to trim.
        if (android.os.Process.isIsolated()) return
        // TRIM_MEMORY_UI_HIDDEN (20) is not a low-memory signal: only the
        // running-critical/background levels unload the model.
        if (container.engine.reserved) {
            // A talk is foreground work: it keeps going (EngineHost.unload
            // leaves a reserved engine alone anyway). Say so in the log.
            if (level == TRIM_MEMORY_RUNNING_CRITICAL) {
                android.util.Log.w("AetherChatApp", "memory is running critical during a talk; it keeps going")
            }
            return
        }
        when (level) {
            TRIM_MEMORY_RUNNING_CRITICAL,
            TRIM_MEMORY_BACKGROUND,
            TRIM_MEMORY_MODERATE,
            TRIM_MEMORY_COMPLETE,
            -> scope.launch { container.engine.unload() }
        }
    }
}
