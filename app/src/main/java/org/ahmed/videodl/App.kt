package org.ahmed.videodl

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Engine.initialize(this)
    }

    companion object {
        @Volatile
        var initializationError: String? = null
    }
}

object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = CompletableDeferred<Unit>()
    val updateStatus = MutableStateFlow(UpdateStatus.CHECKING)

    fun initialize(app: Application) {
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                Aria2c.getInstance().init(app)
                try {
                    val result = YoutubeDL.getInstance().updateYoutubeDL(
                        app,
                        YoutubeDL.UpdateChannel.STABLE,
                    )
                    updateStatus.value = if (result == YoutubeDL.UpdateStatus.DONE) {
                        UpdateStatus.UPDATED
                    } else {
                        UpdateStatus.CURRENT
                    }
                } catch (e: Exception) {
                    updateStatus.value = UpdateStatus.FAILED
                    Log.w("VideoDL", "Unable to update yt-dlp; using bundled version", e)
                }
                initialized.complete(Unit)
            } catch (e: Exception) {
                App.initializationError = e.message ?: e.toString()
                updateStatus.value = UpdateStatus.FAILED
                initialized.completeExceptionally(e)
            }
        }
    }

    suspend fun awaitReady() {
        try {
            initialized.await()
        } catch (e: Exception) {
            throw IllegalStateException(App.initializationError ?: "Unable to initialize downloader", e)
        }
    }

    enum class UpdateStatus {
        CHECKING,
        UPDATED,
        CURRENT,
        FAILED,
    }
}
