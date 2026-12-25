package local.z30.assistant.camera.usb

import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import androidx.core.content.ContextCompat
import java.io.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.camera.ptp.*

internal fun UsbDevice.ptpInterface(): UsbInterface? =
    (0 until interfaceCount).map { getInterface(it) }.firstOrNull {
        it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE &&
            it.interfaceSubclass == 1 && it.interfaceProtocol == 1
    }

internal class UsbPermissionBroker(private val context: Context) {
    private val manager get() = context.getSystemService(UsbManager::class.java)
        ?: throw CameraException(CameraError.NoDevice, "usb.host")
    private val requestIds = AtomicInteger()
    private fun devices() = manager.deviceList.values.filter {
        it.vendorId == 0x04b0 && it.productId == 0x0452 && it.ptpInterface() != null
    }
    fun candidates() = devices().map { UsbCandidate(it.deviceId, "Nikon Z30 · USB #${it.deviceId}") }

    suspend fun attach(id: Int, reconnect: Boolean, onRelease: (() -> Unit) -> Unit,
                       lost: () -> Unit): Pair<UsbManager, UsbDevice> {
        val usb = manager
        val candidates = devices()
        val device = candidates.firstOrNull { it.deviceId == id }
            ?: candidates.singleOrNull()?.takeIf { reconnect }
            ?: throw CameraException(CameraError.NoDevice, "usb.enumerate")
        val token = requestIds.incrementAndGet()
        val action = "${context.packageName}.USB_ACCESS.${UUID.randomUUID()}"
        val result = CompletableDeferred<Boolean>()
        fun present() = usb.deviceList[device.deviceName]?.deviceId == device.deviceId
        val detach = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED && !present()) {
                    result.complete(false)
                    lost()
                }
            }
        }
        ContextCompat.registerReceiver(context, detach, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        onRelease {
            result.complete(false)
            context.unregisterReceiver(detach)
        }
        if (!usb.hasPermission(device)) {
            if (reconnect) throw CameraException(CameraError.PermissionDenied, "usb.reauthorize")
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    if (intent.action == action && !result.isCompleted)
                        result.complete(present() && usb.hasPermission(device))
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
            onRelease { context.unregisterReceiver(receiver) }
            val callback = PendingIntent.getBroadcast(context, token, Intent(action).setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            try {
                usb.requestPermission(device, callback)
                val granted = withTimeoutOrNull(60_000) { result.await() }
                if (granted != true) throw CameraException(CameraError.PermissionDenied, "usb.permission")
            } finally { callback.cancel() }
        }
        if (!present() || !usb.hasPermission(device)) throw CameraException(CameraError.NoDevice, "usb.detached")
        return usb to device
    }
}

internal object UsbBulkChannel {
    fun open(manager: UsbManager, device: UsbDevice): ByteChannel {
        val intf = device.ptpInterface() ?: throw CameraException(CameraError.Unsupported, "usb.interface")
        val endpoints = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
        fun bulk(direction: Int) = endpoints.firstOrNull {
            it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction
        } ?: throw CameraException(CameraError.Unsupported, "usb.bulk")
        val input = bulk(UsbConstants.USB_DIR_IN)
        val output = bulk(UsbConstants.USB_DIR_OUT)
        val connection = manager.openDevice(device) ?: throw CameraException(CameraError.NoDevice, "usb.open")
        if (!connection.claimInterface(intf, true)) {
            connection.close()
            throw CameraException(CameraError.Busy, "usb.claim")
        }
        val closed = AtomicBoolean()
        val source = object : InputStream() {
            private val buffer = ByteArray(16384)
            private var pos = 0
            private var end = 0
            override fun read(): Int {
                val one = ByteArray(1)
                read(one, 0, 1)
                return one[0].toInt() and 255
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                var empty = 0
                while (pos == end) {
                    pos = 0
                    end = connection.bulkTransfer(input, buffer, buffer.size, if (len > 12) 30000 else 5000)
                    if (end < 0 || (end == 0 && ++empty > 2)) throw IOException("USB read")
                }
                val n = minOf(len, end - pos)
                buffer.copyInto(b, off, pos, pos + n)
                pos += n
                return n
            }
        }
        val destination = object : OutputStream() {
            override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                var sent = 0
                while (sent < len) {
                    val n = connection.bulkTransfer(output, b, off + sent, minOf(16384, len - sent), 5000)
                    if (n <= 0) throw IOException("USB write")
                    sent += n
                }
            }
        }
        return ByteChannel(source, destination) {
            if (closed.compareAndSet(false, true)) {
                try { connection.releaseInterface(intf) } finally { connection.close() }
            }
        }
    }
}
