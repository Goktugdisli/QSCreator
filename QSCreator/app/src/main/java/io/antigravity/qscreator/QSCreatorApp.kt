package io.antigravity.qscreator

import android.app.Application
import io.antigravity.qscreator.data.TileRepository
import io.antigravity.qscreator.exec.ShellRunner

class QSCreatorApp : Application() {

    lateinit var repository: TileRepository
        private set

    lateinit var shellRunner: ShellRunner
        private set

    override fun onCreate() {
        super.onCreate()
        repository = TileRepository(this)
        shellRunner = ShellRunner(this, repository)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::shellRunner.isInitialized) {
            shellRunner.onTrimMemory(level)
        }
    }
}
