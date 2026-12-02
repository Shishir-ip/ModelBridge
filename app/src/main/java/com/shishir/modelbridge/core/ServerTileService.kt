package com.shishir.modelbridge.core

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile: one tap toggles the local ModelBridge server.
 * State is refreshed by ServerService via requestListeningState whenever
 * the server starts or stops, so the tile always reflects reality.
 */
class ServerTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        Store.init(this)
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        Store.init(this)
        val s = Store.state.value
        if (s.serverRunning || s.serverStarting) ServerService.stop(this)
        else ServerService.start(this)
        // Optimistic flip; ServerService calls requestListeningState to confirm.
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val running = Store.state.value.serverRunning
        tile.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "ModelBridge"
        tile.contentDescription = if (running) "ModelBridge server on" else "ModelBridge server off"
        tile.updateTile()
    }
}