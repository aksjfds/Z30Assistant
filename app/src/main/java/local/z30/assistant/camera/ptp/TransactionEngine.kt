package local.z30.assistant.camera.ptp

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.transfer.OutputTarget

class TransactionEngine(private val wire: Wire) : Closeable {
    private val lock = ReentrantLock()
    private var counter = 0u
    @Volatile private var closed = false

    private fun request(op: Operation, receive: (ByteArray, Int) -> Unit): Long? = lock.withLock {
        if (closed || counter == UInt.MAX_VALUE) throw CameraException(CameraError.Disconnected, "transaction")
        // Keep M1 read-only at the actual dispatch boundary.
        require(op.code in setOf(0x1001,0x1002,0x1003,0x1004,0x1005,0x1007,0x1008,0x1009,0x100a,0x1014,0x1015))
        val tid = if (op.code == 0x1002) 0u else counter++
        try {
            wire.exchange(op, tid, receive)
        } catch (e: Exception) {
            val requiresSession = op.code == 0x1001 && tid == 0u &&
                e is CameraException && e.code?.toInt() == 0x2003
            if (!requiresSession && (e !is CameraException || e.code == null || e.error == CameraError.InvalidFrame)) {
                closed = true
                runCatching { wire.close() }
            }
            throw e
        }
    }

    fun data(code: Int, vararg arguments: Long): ByteArray {
        require(code != 0x1009)
        val bytes = ByteArrayOutputStream()
        request(Operation(code, arguments.map { it.toUInt() })) { block, n ->
            frame(n <= 32 * 1024 * 1024 - bytes.size(), "dataset.size")
            bytes.write(block, 0, n)
        }
        return bytes.toByteArray()
    }

    fun start(): DeviceInfo {
        val before = try { data(0x1001) } catch (e: CameraException) {
            if (e.code?.toInt() != 0x2003) throw e
            null
        }
        request(Operation(0x1002, listOf(1u), false)) { _, _ -> frame(false) }
        counter = 1u
        return DatasetCodec.device(before ?: data(0x1001))
    }

    suspend fun copy(file: RemoteFile, output: OutputTarget, progress: (Long) -> Unit): CopyResult {
        val context = currentCoroutineContext()
        val hash = MessageDigest.getInstance("SHA-256")
        var count = 0L
        val declared = output.stream().use { stream ->
            request(Operation(0x1009, listOf(file.ref.handle))) { block, n ->
                context.ensureActive()
                frame(n <= (file.size ?: Long.MAX_VALUE) - count, "file.size")
                stream.write(block, 0, n)
                hash.update(block, 0, n)
                count += n
                progress(count)
            }
        }
        if (file.size != null && count != file.size) throw CameraException(CameraError.IntegrityFailed, "copy")
        val source = when {
            declared != null -> LengthSource.DataHeader
            file.size != null -> LengthSource.ObjectInfo
            else -> LengthSource.Unknown
        }
        return CopyResult(count, digest(hash.digest()), true, source)
    }

    override fun close() {
        if (lock.tryLock()) {
            try {
                if (!closed && counter > 0u) runCatching {
                    request(Operation(0x1003, input = false)) { _, _ -> frame(false) }
                }
            } finally { lock.unlock() }
        }
        closed = true
        wire.close()
    }
}

internal class PtpOperations(private val engine: TransactionEngine, private val backend: Backend,
                             private val step: (ConnectStep) -> Unit = {}) :
    UnavailableCameraPort(false) {
    private lateinit var device: DeviceCaps

    override suspend fun open(target: local.z30.assistant.camera.model.Target, epoch: UUID): DeviceCaps {
        val info = engine.start()
        val identity = z30Identity(info.maker, info.model, info.serial)
        step(ConnectStep.Storage)
        val stores = try {
            DatasetCodec.ids(engine.data(0x1004)).filter { it and 0xffffu != 0u }.map { id ->
                DatasetCodec.store(engine.data(0x1005, id.toLong()), epoch, id)
            }
        } catch (e: CameraException) {
            if (e.error != CameraError.NoCard) throw e
            emptyList()
        }
        val battery = if (0x5001 in info.props && 0x1014 in info.ops) {
            try {
                val desc = DatasetCodec.descriptor(engine.data(0x1014, 0x5001))
                val range = desc.range
                if (range != null && range.min.raw == 0L && range.max.raw == 100L) desc.current.raw.toInt() else null
            } catch (e: CameraException) {
                if (e.error != CameraError.Unsupported) throw e
                null
            }
        } else null
        device = readCaps(epoch, backend, info.firmware, identity, stores, info.ops, battery)
        stores.firstOrNull()?.let {
            handles(it, HandleScope.Root)
            device = device.rootRead()
        }
        return device
    }

    override suspend fun stores() = device.storage

    override suspend fun handles(store: Store, scope: HandleScope): List<UInt> {
        if (store !in device.storage) throw CameraException(CameraError.StaleEpoch, "store")
        val parent = when (scope) {
            HandleScope.Root -> UInt.MAX_VALUE
            HandleScope.All -> 0u
            is HandleScope.Children -> scope.parentHandle
        }
        return DatasetCodec.ids(engine.data(0x1007, store.id.toLong(), 0, parent.toLong()))
    }

    private fun raw(ref: ObjectRef): RemoteFile {
        if (ref.epoch != device.epoch || device.storage.none { it.id == ref.storageId })
            throw CameraException(CameraError.StaleEpoch, "file")
        return DatasetCodec.info(engine.data(0x1008, ref.handle.toLong()), ref)
    }

    override suspend fun info(ref: ObjectRef): RemoteFile {
        val file = raw(ref)
        val path = mutableListOf<String>()
        val visited = mutableSetOf(ref.handle)
        var next = file.parent
        while (next != 0u && next != UInt.MAX_VALUE) {
            frame(visited.add(next) && visited.size <= 64, "directory")
            val folder = raw(ref.copy(handle = next))
            path.add(folder.name)
            next = folder.parent
        }
        return file.copy(directory = path.asReversed().joinToString("/"))
    }

    override suspend fun thumb(ref: ObjectRef): ByteArray? {
        if (device.availability(Capability.Thumbnail).status != Support.Declared) return null
        raw(ref)
        return try { engine.data(0x100a, ref.handle.toLong()) } catch (e: CameraException) {
            if (e.code?.toInt() == 0x2010) null else throw e
        }
    }

    override suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit): CopyResult {
        val file = raw(ref)
        if (file.format.toInt() == 0x3001 || (backend == Backend.UsbPtp && file.size == null))
            throw CameraException(CameraError.Unsupported, "copy.size")
        return engine.copy(file, sink, progress)
    }

    override suspend fun close() = engine.close()
}
