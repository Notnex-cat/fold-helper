package com.notnex.foldhelper

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.StringRes

/** Плитка в шторке с двумя состояниями: активна, когда включено. Наследники нужны как отдельные сервисы в манифесте. */
abstract class ToggleTileService : TileService() {
    protected abstract fun isOn(): Boolean
    protected abstract fun setOn(on: Boolean)

    @get:StringRes protected abstract val subtitleOn: Int
    @get:StringRes protected abstract val subtitleOff: Int

    override fun onStartListening() = render()

    override fun onClick() {
        setOn(!isOn())
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val on = isOn()
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = getString(if (on) subtitleOn else subtitleOff)
        tile.updateTile()
    }
}
