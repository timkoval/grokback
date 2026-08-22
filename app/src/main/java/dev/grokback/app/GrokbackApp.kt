package dev.grokback.app

import android.app.Application
import dev.grokback.app.data.PairingStore

class GrokbackApp : Application() {
    lateinit var pairingStore: PairingStore
        private set

    override fun onCreate() {
        super.onCreate()
        pairingStore = PairingStore(this)
    }
}
