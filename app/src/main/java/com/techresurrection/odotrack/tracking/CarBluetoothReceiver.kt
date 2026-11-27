package com.techresurrection.odotrack.tracking

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.techresurrection.odotrack.core.CarEvent
import com.techresurrection.odotrack.data.Prefs

/**
 * Notes when the phone connects to or disconnects from a car's Bluetooth.
 * Only cars are recorded (your chosen car, or anything that reports itself as
 * car audio or a hands-free kit), so headphones and speakers are ignored.
 * Nothing leaves the phone: the log only decides whose car a trip was in.
 */
class CarBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
        val device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val prefs = Prefs(context)
        try {
            val isMine = device.address.equals(prefs.myCarAddress, ignoreCase = true)
            if (isMine || isCar(device)) {
                prefs.addCarEvent(CarEvent(device.address, connected, System.currentTimeMillis()))
            }
        } catch (_: SecurityException) {
            // Permission was revoked between the check and the call.
        }
    }

    companion object {
        fun isCar(device: BluetoothDevice): Boolean = try {
            when (device.bluetoothClass?.deviceClass) {
                BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
                BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> true
                else -> false
            }
        } catch (_: SecurityException) { false }
    }
}
