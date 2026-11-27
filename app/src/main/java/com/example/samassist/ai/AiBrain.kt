package com.example.samassist.ai

import android.content.Context
import android.util.Log
import com.example.samassist.SamPrefs
import com.example.samassist.agent.PhoneControl
import com.example.samassist.agent.SamAgent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * Owns the on-device model: loads it when listening starts, frees it when listening stops,
 * and runs requests one at a time on its own thread.
 */
object AiBrain {

    sealed class State {
        object Off : State()
        object NoModel : State()
        object Loading : State()
        data class Ready(val onGpu: Boolean) : State()
        object Busy : State()
        data class Failed(val reason: String) : State()
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state.asStateFlow()

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "sam-ai").apply { priority = Thread.NORM_PRIORITY } }
    private var agent: SamAgent? = null
    private var onGpu = false

    val isReady: Boolean get() = _state.value is State.Ready
    val isBusy: Boolean get() = _state.value is State.Busy

    /** Loads the chosen model in the background if it's downloaded and the AI is switched on. */
    fun start(context: Context) {
        val app = context.applicationContext
        worker.execute {
            if (agent != null) return@execute
            if (!SamPrefs.aiEnabled(app)) {
                _state.value = State.Off
                return@execute
            }
            val model = AiModel.byName(SamPrefs.aiModel(app))
            if (!ModelManager.isDownloaded(app, model)) {
                _state.value = State.NoModel
                return@execute
            }
            _state.value = State.Loading
            val path = ModelManager.file(app, model).absolutePath
            val cache = app.cacheDir.absolutePath
            // The graphics chip is several times faster; not every phone supports it, so fall back.
            val attempts = if (SamPrefs.aiGpu(app)) listOf(true, false) else listOf(false)
            for (gpu in attempts) {
                try {
                    val a = SamAgent(path, cache, useGpu = gpu, log = { Log.i(TAG, it) })
                    a.load()
                    agent = a
                    onGpu = gpu
                    _state.value = State.Ready(gpu)
                    return@execute
                } catch (t: Throwable) {
                    Log.w(TAG, "Loading on ${if (gpu) "GPU" else "CPU"} failed", t)
                    if (!gpu) _state.value = State.Failed(t.message ?: t.javaClass.simpleName)
                }
            }
        }
    }

    /** Frees the model's memory. */
    fun stop() {
        agent?.cancel()
        worker.execute {
            agent?.close()
            agent = null
            _state.value = State.Off
        }
    }

    /** Reloads, e.g. after a different model was chosen. */
    fun restart(context: Context) {
        stop()
        start(context)
    }

    fun cancel() {
        agent?.cancel()
    }

    /** Runs [request] in the background; [done] gets the result (or an error message) on that thread. */
    fun run(request: String, phone: PhoneControl, done: (SamAgent.Result?, String?) -> Unit) {
        val a = agent
        if (a == null || _state.value !is State.Ready) {
            done(null, "My AI brain isn't ready yet.")
            return
        }
        _state.value = State.Busy
        worker.execute {
            try {
                done(a.run(request, phone), null)
            } catch (t: Throwable) {
                Log.w(TAG, "Request failed", t)
                done(null, "Sorry, something went wrong while thinking.")
            } finally {
                if (agent != null) _state.value = State.Ready(onGpu)
            }
        }
    }

    private const val TAG = "SamAI"
}
