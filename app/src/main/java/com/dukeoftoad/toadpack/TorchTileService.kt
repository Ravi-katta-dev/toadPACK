package com.dukeoftoad.toadpack

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class TorchTileService : TileService() {
    private var flashCameraId: String? = null

    override fun onStartListening() {
        super.onStartListening()
        val camera = getSystemService(CameraManager::class.java)
        flashCameraId = camera.cameraIdList.firstOrNull { id ->
            camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        qsTile?.apply {
            label = "toadPACK Torch"
            state = if (flashCameraId == null) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val id = flashCameraId ?: return
        val enabled = qsTile?.state != Tile.STATE_ACTIVE
        runCatching { getSystemService(CameraManager::class.java).setTorchMode(id, enabled) }
            .onSuccess {
                qsTile?.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                qsTile?.updateTile()
            }
            .onFailure {
                qsTile?.state = Tile.STATE_UNAVAILABLE
                qsTile?.updateTile()
            }
    }
}
