package com.dukeoftoad.toadpack

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class TorchTileService : TileService() {
    private var flashCameraId: String? = null
    private var cameraManager: CameraManager? = null

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != flashCameraId) return
            getSharedPreferences("torch_control", MODE_PRIVATE)
                .edit().putBoolean("actual_on", enabled).apply()
            refreshTile(enabled)
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cameraId == flashCameraId) {
                getSharedPreferences("torch_control", MODE_PRIVATE)
                    .edit().putBoolean("actual_on", false).apply()
                qsTile?.state = Tile.STATE_UNAVAILABLE
                qsTile?.updateTile()
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        val camera = getSystemService(CameraManager::class.java)
        cameraManager = camera
        flashCameraId = runCatching {
            camera.cameraIdList.firstOrNull { id ->
                camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
        qsTile?.label = "toadPACK Torch"
        if (flashCameraId == null) {
            qsTile?.state = Tile.STATE_UNAVAILABLE
            qsTile?.updateTile()
            return
        }
        runCatching { camera.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper())) }
        refreshTile(getSharedPreferences("torch_control", MODE_PRIVATE).getBoolean("actual_on", false))
    }

    override fun onStopListening() {
        cameraManager?.let { runCatching { it.unregisterTorchCallback(torchCallback) } }
        cameraManager = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val id = flashCameraId ?: return
        val prefs = getSharedPreferences("torch_control", MODE_PRIVATE)
        if (prefs.getBoolean("sos_active", false)) {
            refreshTile(prefs.getBoolean("actual_on", false))
            return
        }
        val actualOn = prefs.getBoolean("actual_on", false)
        // CameraManager's callback is the source of truth. Do not optimistically
        // persist the requested state: the camera may reject or delay the change.
        runCatching { getSystemService(CameraManager::class.java).setTorchMode(id, !actualOn) }
            .onSuccess { refreshTile(actualOn) }
            .onFailure {
                qsTile?.state = Tile.STATE_UNAVAILABLE
                qsTile?.updateTile()
            }
    }

    private fun refreshTile(enabled: Boolean) {
        qsTile?.apply {
            label = if (getSharedPreferences("torch_control", MODE_PRIVATE).getBoolean("sos_active", false)) {
                "toadPACK SOS active"
            } else {
                "toadPACK Torch"
            }
            state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }
}
