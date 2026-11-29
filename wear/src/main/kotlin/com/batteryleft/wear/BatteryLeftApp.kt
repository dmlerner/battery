package com.batteryleft.wear

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.batteryleft.shared.Battery

class BatteryLeftApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Battery.onSampled = ::refreshSurfaces
        Battery.schedule(this)
    }

    companion object {
        fun refreshSurfaces(context: Context) {
            for (cls in listOf(PercentFirstComplication::class.java, TimeFirstComplication::class.java, OneLineComplication::class.java)) {
                ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, cls)).requestUpdateAll()
            }
            TileService.getUpdater(context).requestUpdate(BatteryTileService::class.java)
        }
    }
}
