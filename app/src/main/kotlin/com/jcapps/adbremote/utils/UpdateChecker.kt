package com.jcapps.adbremote.utils

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.jcapps.adbremote.BuildConfig
import com.jcapps.adbremote.Constants
import com.jcapps.adbremote.dialogs.DialogUpdate
import com.jcapps.adbremote.model.AppUpdate
import com.jcapps.adbremote.ui.BaseActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Asks GitHub for the latest release and shows [DialogUpdate] when it is newer than this build.
 * Replaces the original's remote configuration, which offered the updates of the original app.
 */
class UpdateChecker(private val activity: BaseActivity) {

    private var job: Job? = null
    private var isStarted = false
    private var isLoaded = false
    private var isUpdateShown = false

    /** Found while the activity was in the background, shown by [onResume]. */
    private var pendingUpdate: AppUpdate? = null

    fun start() {
        isStarted = true
        load()
    }

    /** The first attempt may have failed without a network. */
    fun onNetworkAvailable() {
        if (isStarted) load()
    }

    fun onResume() {
        pendingUpdate?.let(::show)
    }

    private fun load() {
        if (isLoaded || job?.isActive == true) return
        job = activity.lifecycleScope.launch {
            val update = try {
                withContext(Dispatchers.IO) { fetchUpdate() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch // offline or GitHub unavailable: tried again with the next network
            }
            isLoaded = true
            if (update != null) show(update)
        }
    }

    private fun show(update: AppUpdate) {
        if (isUpdateShown) return
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            pendingUpdate = update
            return
        }
        pendingUpdate = null
        isUpdateShown = true
        DialogUpdate.show(activity.supportFragmentManager, update)
    }

    /** The latest release, or null when it is not newer or the user ignored it. */
    private fun fetchUpdate(): AppUpdate? {
        val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
        val request = Request.Builder()
            .url(Constants.LATEST_RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .build()
        val release = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "GitHub answered ${response.code}" }
            Gson().fromJson(response.body!!.string(), Release::class.java)
        }
        val version = release.tag?.removePrefix("v") ?: return null
        if (!isNewer(version, BuildConfig.VERSION_NAME)) return null
        val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
        if (prefs.getString(KEY_IGNORED_VERSION, null) == version) return null
        // the release also carries the nav helper's APK
        val apk = release.assets.orEmpty().firstOrNull {
            it.name.orEmpty().startsWith("ADB-Remote") && it.name.orEmpty().endsWith(".apk")
        }
        return AppUpdate(
            version = version,
            title = release.name?.takeIf { it.isNotBlank() } ?: version,
            notes = release.notes.orEmpty(),
            downloadUrl = apk?.url ?: release.pageUrl ?: return null,
        )
    }

    private class Release(
        @SerializedName("tag_name") val tag: String? = null,
        @SerializedName("name") val name: String? = null,
        @SerializedName("body") val notes: String? = null,
        @SerializedName("html_url") val pageUrl: String? = null,
        @SerializedName("assets") val assets: List<Asset>? = null,
    )

    private class Asset(
        @SerializedName("name") val name: String? = null,
        @SerializedName("browser_download_url") val url: String? = null,
    )

    companion object {
        const val KEY_IGNORED_VERSION = "ignored_update"

        /** Compares number by number ("1.10.0" > "1.9.2"); a suffix like "-qa" is ignored. */
        fun isNewer(version: String, current: String): Boolean {
            val a = numbers(version)
            val b = numbers(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
                if (difference != 0) return difference > 0
            }
            return false
        }

        private fun numbers(version: String): List<Int> =
            version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    }
}
