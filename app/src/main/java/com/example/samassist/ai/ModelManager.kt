package com.example.samassist.ai

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.example.samassist.SamPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/** The AI models SamAssist can use. All are free (Apache 2.0) and run fully on the phone. */
enum class AiModel(
    val title: String,
    val description: String,
    val fileName: String,
    val url: String,
    val sizeBytes: Long
) {
    GEMMA_E2B(
        "Gemma 4 E2B (recommended)",
        "Fast and capable. About 2.6 GB.",
        "gemma-4-E2B-it.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
        2_588_147_712L
    ),
    GEMMA_E4B(
        "Gemma 4 E4B (smarter, slower)",
        "Better at long tasks, roughly half the speed. About 3.7 GB.",
        "gemma-4-E4B-it.litertlm",
        "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
        3_659_530_240L
    );

    companion object {
        fun byName(name: String?): AiModel = entries.firstOrNull { it.name == name } ?: GEMMA_E2B
    }
}

/**
 * Downloads models with Android's DownloadManager (resumes after drops, shows a notification,
 * keeps going if the app closes) into the app's own storage, and reports progress.
 */
object ModelManager {

    sealed class State {
        object NotDownloaded : State()
        data class Downloading(val fraction: Float, val bytes: Long) : State()
        object Downloaded : State()
        data class Failed(val reason: String) : State()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<AiModel, State>>(emptyMap())
    val states: StateFlow<Map<AiModel, State>> = _states.asStateFlow()
    private var watcher: Job? = null

    fun file(context: Context, model: AiModel): File =
        File(context.getExternalFilesDir("models") ?: File(context.filesDir, "models"), model.fileName)

    fun isDownloaded(context: Context, model: AiModel): Boolean {
        val f = file(context, model)
        return f.exists() && f.length() > model.sizeBytes * 0.95
    }

    /** Re-reads what's on disk and any running download. Call when a screen opens. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val map = AiModel.entries.associateWith { model ->
            when {
                isDownloaded(app, model) -> State.Downloaded
                SamPrefs.downloadId(app, model.name) != null -> State.Downloading(0f, 0)
                else -> State.NotDownloaded
            }
        }
        _states.value = map
        if (map.values.any { it is State.Downloading }) watch(app)
    }

    /** Starts the download. [wifiOnly] waits for Wi-Fi rather than using mobile data. */
    fun download(context: Context, model: AiModel, wifiOnly: Boolean = true) {
        val app = context.applicationContext
        if (isDownloaded(app, model)) {
            refresh(app)
            return
        }
        val target = file(app, model)
        target.parentFile?.mkdirs()
        target.delete()
        val dm = app.getSystemService(DownloadManager::class.java)
        val request = DownloadManager.Request(Uri.parse(model.url))
            .setTitle("SamAssist AI brain")
            .setDescription(model.title)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(target))
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(false)
        val id = dm.enqueue(request)
        SamPrefs.setDownloadId(app, model.name, id)
        update(model, State.Downloading(0f, 0))
        watch(app)
    }

    fun cancel(context: Context, model: AiModel) {
        val app = context.applicationContext
        SamPrefs.downloadId(app, model.name)?.let { app.getSystemService(DownloadManager::class.java).remove(it) }
        SamPrefs.setDownloadId(app, model.name, null)
        file(app, model).delete()
        update(model, State.NotDownloaded)
    }

    fun delete(context: Context, model: AiModel) {
        cancel(context, model)
    }

    private fun update(model: AiModel, state: State) {
        _states.value = _states.value.toMutableMap().apply { put(model, state) }
    }

    private fun watch(app: Context) {
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            val dm = app.getSystemService(DownloadManager::class.java)
            while (isActive) {
                var anyRunning = false
                for (model in AiModel.entries) {
                    val id = SamPrefs.downloadId(app, model.name) ?: continue
                    dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                        if (!c.moveToFirst()) {
                            SamPrefs.setDownloadId(app, model.name, null)
                            update(model, if (isDownloaded(app, model)) State.Downloaded else State.NotDownloaded)
                            return@use
                        }
                        val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                            .takeIf { it > 0 } ?: model.sizeBytes
                        when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> {
                                SamPrefs.setDownloadId(app, model.name, null)
                                update(model, State.Downloaded)
                            }
                            DownloadManager.STATUS_FAILED -> {
                                val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                                SamPrefs.setDownloadId(app, model.name, null)
                                update(model, State.Failed("Download failed (code $reason). Try again."))
                            }
                            else -> {
                                anyRunning = true
                                update(model, State.Downloading(done.toFloat() / total, done))
                            }
                        }
                    }
                }
                if (!anyRunning) break
                delay(1000)
            }
        }
    }
}
