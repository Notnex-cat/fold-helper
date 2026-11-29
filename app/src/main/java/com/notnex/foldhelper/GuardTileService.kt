package com.notnex.foldhelper

/** Плитка в шторке: активна — жест слева отключён. */
class GuardTileService : ToggleTileService() {
    override fun isOn() = Guard.isOn(this)
    override fun setOn(on: Boolean) = Guard.set(this, on)
    override val subtitleOn = R.string.tile_left_off
    override val subtitleOff = R.string.tile_left_on
}
