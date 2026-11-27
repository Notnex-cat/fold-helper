package com.notnex.gestureguard

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Плитка в шторке: активна — жест слева отключён. */
class GuardTileService : TileService() {

    override fun onStartListening() = render()

    override fun onClick() {
        Guard.set(this, !Guard.isOn(this))
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val on = Guard.isOn(this)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (on) "Отключён" else "Работает"
        tile.updateTile()
    }
}
