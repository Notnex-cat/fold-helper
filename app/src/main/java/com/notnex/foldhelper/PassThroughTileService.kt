package com.notnex.foldhelper

/** Плитка в шторке: активна — телефон питается от кабеля мимо аккумулятора. */
class PassThroughTileService : ToggleTileService() {
    override fun isOn() = PassThrough.isOn(this)
    override fun setOn(on: Boolean) {
        PassThrough.set(this, on)
    }
    override val subtitleOn = R.string.tile_power_on
    override val subtitleOff = R.string.tile_power_off
}
