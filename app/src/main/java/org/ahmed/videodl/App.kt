package org.ahmed.videodl

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
            private set
    }
}

object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = CompletableDeferred<Unit>()

    fun initialize(app: Application) {
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                Aria2c.getInstance().init(app)
                initialized.complete(Unit)
            } catch (e: Exception) {
                App.initializationError = e.message ?: e.toString()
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
}
