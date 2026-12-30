package studio.audio

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal class DiscoveryTasks(private val app: StudioApplication) {
    private val preferences = app.getSharedPreferences("audio-studio", Context.MODE_PRIVATE)
    private val scheduler = app.getSystemService(JobScheduler::class.java)
    private val caches = SearchSite.entries.associateWith { DiscoveryCache(app, it) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobId = 63001
    private var visible = false
    private var running: Job? = null
    private var warming: Job? = null
    var enabled by mutableStateOf(preferences.getBoolean("discovery_background", true))
        private set
    private val visits get() = preferences.getString("discovery_visits", "").orEmpty()
        .split(',').mapNotNull { it.toLongOrNull() }
    private var allowed by mutableStateOf(preferences.getStringSet("discovery_allowed", emptySet()).orEmpty().toSet())
    private val selected get() = SearchSite.entries.filter {
        preferences.getBoolean(it.preference, it == SearchSite.YOUTUBE)
    }.toSet()
    private val sites get() = scheduledSites(enabled, allowed, selected)

    fun cache(site: SearchSite) = caches.getValue(site)

    fun authorized(site: SearchSite) = site.preference in allowed

    /** Ranking can consult already cached lists. This never starts another request. */
    fun peers(site: SearchSite): List<TasteRadio> = selected.asSequence()
        .filter { it != site && authorized(it) }.flatMap { cache(it).state.radios }.toList()

    fun enter() {
        visible = true
        running?.cancel()
        // Local files only. No media scan, network access or player startup.
        // Joining this read in the shelf avoids re-parsing the same catalogue.
        if (allowed.isNotEmpty() && warming?.isActive != true) {
            warming = scope.launch {
                for (site in selected) if (authorized(site)) cache(site).load()
            }
        }
        if (!enabled) return
        val times = discoveryVisits(visits, System.currentTimeMillis(), true)
        preferences.edit().putString("discovery_visits", times.joinToString(",")).apply()
        if (allowed.isNotEmpty()) schedule()
    }

    fun leave() {
        visible = false
        warming?.cancel()
    }

    fun enable(value: Boolean) {
        enabled = value
        val edit = preferences.edit().putBoolean("discovery_background", value)
        if (!value) {
            edit.remove("discovery_visits")
            running?.cancel()
        }
        edit.apply()
        schedule()
    }

    /** Enabling a source for search never enables background submission. */
    fun allow(requested: Set<SearchSite>) {
        val next = (allowed + requested.intersect(selected).map { it.preference }).toSet()
        if (allowed == next) return
        allowed = next
        preferences.edit().putStringSet("discovery_allowed", next).apply()
        schedule()
    }

    fun retain(sources: Set<SearchSite>) {
        val next = allowed.intersect(sources.map { it.preference }.toSet())
        if (allowed == next) return
        running?.cancel()
        allowed = next
        preferences.edit().putStringSet("discovery_allowed", next).apply()
        schedule()
    }

    private fun schedule() {
        val scheduler = scheduler ?: return
        if (sites.isEmpty()) {
            scheduler.cancel(jobId)
            return
        }
        val period = discoveryInterval(visits, System.currentTimeMillis())
        if (scheduler.getPendingJob(jobId)?.intervalMillis == period) return
        val request = JobInfo.Builder(jobId, ComponentName(app, DiscoveryJob::class.java))
            .setPersisted(true)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(period, 15 * 60_000L)
            .build()
        scheduler.schedule(request)
    }

    fun run(finish: () -> Unit): Boolean {
        if (visible || running != null || sites.isEmpty()) return false
        // Launch on the next main-loop turn so the service owns the job before
        // an immediately available cache or cancellation can finish it.
        running = scope.launch(Dispatchers.Main) {
            try {
                withTimeoutOrNull(65_000L) { prepare() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Storage may be locked or a media grant may have been withdrawn.
                // Keep the last complete page and wait for the next regular run.
            }
        }.also { job ->
            job.invokeOnCompletion {
                scope.launch {
                    if (running === job) {
                        running = null
                        finish()
                        schedule()
                    }
                }
            }
        }
        return true
    }

    fun stop() {
        val previous = running
        running = null
        previous?.cancel()
    }

    private suspend fun prepare() = coroutineScope {
        val now = System.currentTimeMillis()
        val pending = sites.filter { site ->
            val snapshot = cache(site).load()
            // Don't replace a fresh, as-yet unheard batch on every wakeup.
            snapshot.preparedAt == 0L || now - snapshot.preparedAt !in 0 until DISCOVERY_DAY
        }
        if (pending.isEmpty()) return@coroutineScope
        val library = MusicLibrary(app)
        val book = library.load()
        val recent = library.recent(book)
        val device = DeviceBrowser(app, this).forSearch()
        val music = withContext(Dispatchers.Default) {
            discoveryLibrary(book, recent, device?.music.orEmpty()) { ensureActive() }
        }
        val metered = app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false
        // First prepare locally on metered networks. Bound all other work to
        // one library anchor per source, one source at a time.
        for (site in pending) {
            ensureActive()
            if (visible || site !in sites) break
            val store = cache(site)
            val snapshot = store.state
            if (music.isEmpty() && snapshot.positive.isEmpty()) continue
            try {
                val local = !needsDiscoveryLookup(snapshot, music, now, metered)
                val context = peers(site)
                var result = buildDiscovery(site, music, snapshot, app.catalogAudio, !local, context, background = true)
                if (local && result.picks.isEmpty() && !metered) {
                    result = buildDiscovery(site, music, snapshot, app.catalogAudio, true, context, background = true)
                }
                ensureActive()
                if (!visible && site in sites && snapshot === store.state) {
                    store.publish(snapshot.prepared(result, now), scope).join()
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // An unavailable provider must not affect the other sections.
            }
        }
    }
}

class DiscoveryJob : JobService() {
    private val tasks get() = (application as StudioApplication).discoveryTasks

    override fun onStartJob(params: JobParameters): Boolean = tasks.run { jobFinished(params, false) }

    override fun onStopJob(params: JobParameters): Boolean {
        tasks.stop()
        return false
    }
}
