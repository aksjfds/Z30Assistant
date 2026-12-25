package local.z30.assistant.camera.network

import android.content.Context
import android.net.*
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import local.z30.assistant.camera.model.CameraError
import local.z30.assistant.camera.model.CameraException
import local.z30.assistant.camera.ptp.ByteChannel

internal fun parseLocalAddress(text: String): Inet4Address {
    val parts = text.split('.')
    fun invalid(): Nothing = throw CameraException(CameraError.InvalidAddress, "wifi.address")
    if (parts.size != 4) invalid()
    val bytes = parts.map {
        if (it.length !in 1..3 || it.any { c -> c !in '0'..'9' } || it.toInt() > 255) invalid()
        it.toInt().toByte()
    }.toByteArray()
    val ip = InetAddress.getByAddress(bytes) as Inet4Address
    if (!ip.isSiteLocalAddress && !ip.isLinkLocalAddress) invalid()
    return ip
}

internal fun sameSubnet(source: InetAddress, prefix: Int, destination: Inet4Address): Boolean {
    if (source !is Inet4Address || prefix !in 1..32) return false
    val difference = java.nio.ByteBuffer.wrap(source.address).int xor
        java.nio.ByteBuffer.wrap(destination.address).int
    return (difference ushr (32 - prefix)) == 0
}

internal class WifiNetworkSelector(context: Context) {
    private val manager = checkNotNull(context.getSystemService(ConnectivityManager::class.java))

    @Suppress("DEPRECATION")
    fun select(address: String, previous: Long?, release: (() -> Unit) -> Unit,
               lost: () -> Unit): Pair<Network, Inet4Address> {
        val networks = manager.allNetworks.filter {
            manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        val network = networks.singleOrNull() ?: throw CameraException(CameraError.NoNetwork, "wifi.select")
        if (previous != null && previous != network.networkHandle)
            throw CameraException(CameraError.IdentityChanged, "wifi.changed")
        val props = manager.getLinkProperties(network) ?: throw CameraException(CameraError.NoNetwork, "wifi.link")
        val gateway = props.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
        val ip = parseLocalAddress(address.ifBlank {
            gateway?.hostAddress ?: throw CameraException(CameraError.NeedsGateway, "wifi.gateway")
        })
        if (props.linkAddresses.any { it.address == ip } ||
            props.linkAddresses.none { sameSubnet(it.address, it.prefixLength, ip) })
            throw CameraException(CameraError.InvalidAddress, "wifi.subnet")
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(n: Network) { if (network == n) lost() }
        }
        manager.registerNetworkCallback(NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
        release { manager.unregisterNetworkCallback(callback) }
        return network to ip
    }
}

internal object BoundSocketChannel {
    fun open(network: Network, address: Inet4Address, release: (() -> Unit) -> Unit): Socket {
        val socket = Socket()
        release { socket.close() }
        network.bindSocket(socket)
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.soTimeout = 8000
        socket.connect(InetSocketAddress(address, 15740), 8000)
        return socket
    }
    fun channel(socket: Socket) = ByteChannel(socket.getInputStream(), socket.getOutputStream()) { socket.close() }
}
