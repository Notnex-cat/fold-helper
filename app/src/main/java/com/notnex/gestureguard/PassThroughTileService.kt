package com.notnex.gestureguard

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Плитка в шторке: активна — телефон питается от кабеля мимо аккумулятора. */
class PassThroughTileService : TileService() {

    override fun onStartListening() = render()

    override fun onClick() {
        PassThrough.set(this, !PassThrough.isOn(this))
        render()
    }

    private fun render() {
        val tile = qsTile ?: return
        val on = PassThrough.isOn(this)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (on) "Мимо аккумулятора" else "Через аккумулятор"
        tile.updateTile()
    }
}
