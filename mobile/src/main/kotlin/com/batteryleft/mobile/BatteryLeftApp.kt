package com.batteryleft.mobile

import android.app.Application
import android.content.Context
import androidx.glance.appwidget.updateAll
import com.batteryleft.shared.Battery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BatteryLeftApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Battery.onSampled = ::refreshSurfaces
        Battery.schedule(this)
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun refreshSurfaces(context: Context) {
            scope.launch { runCatching { BatteryWidget().updateAll(context.applicationContext) } }
        }
    }
}
