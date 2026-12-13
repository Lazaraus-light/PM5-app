package io.github.lazaraus.pm5app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid

/** A BWM seen during a scan (or already bonded). */
data class FoundDevice(val address: String, val name: String, val rssi: Int?, val bonded: Boolean)

/**
 * Scans for Proxmark5 BWMs. The advertised name is user-configurable
 * (`bwm name`), so a device matches on the AE86 service UUID *or* a name that
 * starts with "Proxmark". Results are de-duplicated by address.
 */
@SuppressLint("MissingPermission") // callers check BLUETOOTH_SCAN / CONNECT
class BwmScanner(context: Context, private val onUpdate: (List<FoundDevice>) -> Unit) {

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val found = LinkedHashMap<String, FoundDevice>()
    private var scanning = false

    private val serviceUuid = ParcelUuid(BwmBleLink.SERVICE_UUID)

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)
    }

    private fun handle(r: ScanResult) {
        val rec = r.scanRecord
        val name = rec?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: ""
        val hasService = rec?.serviceUuids?.contains(serviceUuid) == true
        if (!BwmProtocol.looksLikeBwm(name, hasService)) return
        val prev = found[r.device.address]
        found[r.device.address] = FoundDevice(
            r.device.address,
            name.ifEmpty { prev?.name ?: BwmProtocol.DEFAULT_NAME },
            r.rssi,
            r.device.bondState == BluetoothDevice.BOND_BONDED,
        )
        onUpdate(found.values.toList())
    }

    fun start(): Boolean {
        val a = adapter ?: return false
        if (!a.isEnabled) return false
        found.clear()
        // Bonded BWMs are listed straight away (they may not be advertising discoverably).
        a.bondedDevices
            ?.filter { (it.name ?: "").startsWith("Proxmark", ignoreCase = true) && it.type != BluetoothDevice.DEVICE_TYPE_CLASSIC }
            ?.forEach { found[it.address] = FoundDevice(it.address, it.name ?: BwmProtocol.DEFAULT_NAME, null, true) }
        onUpdate(found.values.toList())
        val scanner = a.bluetoothLeScanner ?: return false
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        // No hardware filter: the name can sit in the scan response and filters
        // on name/service would hide renamed devices on some stacks.
        scanner.startScan(null, settings, callback)
        scanning = true
        return true
    }

    fun stop() {
        if (!scanning) return
        scanning = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(callback) }
    }
}
