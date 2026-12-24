package com.example.jarvix

import android.app.Application
import com.example.jarvix.di.JarvixContainer

/**
 * Application entrypoint holding the shared [JarvixContainer] across [MainActivity]
 * and [com.example.jarvix.ui.overlay.AssistantOverlayActivity].
 */
class JarvixApplication : Application() {

    val container: JarvixContainer by lazy {
        JarvixContainer(applicationContext).also { it.ensureStarted() }
    }

    override fun onTerminate() {
        container.release()
        super.onTerminate()
    }
}
