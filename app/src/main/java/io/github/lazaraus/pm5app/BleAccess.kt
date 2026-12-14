package io.github.lazaraus.pm5app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Runtime permissions and adapter checks needed before scanning or connecting. */
object BleAccess {

    /** Permissions to request. POST_NOTIFICATIONS is optional: refusing it only hides the notification. */
    @SuppressLint("InlinedApi") // each permission is added only on the API level that defines it
    fun permissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= 31) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()

    fun isRequired(permission: String) = permission != Manifest.permission.POST_NOTIFICATIONS

    fun missing(ctx: Context) = permissions().filter {
        ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
    }

    fun granted(ctx: Context) = missing(ctx).none(::isRequired)

    fun bluetoothOn(ctx: Context) =
        ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    @SuppressLint("MissingPermission") // only called once permissions are granted
    fun phoneBonded(ctx: Context, address: String): Boolean = runCatching {
        ctx.getSystemService(BluetoothManager::class.java)?.adapter
            ?.getRemoteDevice(address)?.bondState == BluetoothDevice.BOND_BONDED
    }.getOrDefault(false)
}
