package local.z30.assistant.camera.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.mtp.MtpDevice
import java.util.UUID
import local.z30.assistant.camera.*
import local.z30.assistant.camera.model.*
import local.z30.assistant.camera.model.Target
import local.z30.assistant.camera.ptp.DatasetCodec
import local.z30.assistant.transfer.DescriptorTarget
import local.z30.assistant.transfer.OutputTarget

internal class MtpReadPort(private val usb: UsbManager, private val device: UsbDevice,
                           private val step: (ConnectStep) -> Unit) :
    UnavailableCameraPort(false) {
    private val mtp = MtpDevice(device)
    private lateinit var caps: DeviceCaps

    override suspend fun open(target: Target, epoch: UUID): DeviceCaps {
        val connection = usb.openDevice(device) ?: throw CameraException(CameraError.NoDevice, "mtp.usb")
        if (!mtp.open(connection)) {
            connection.close()
            throw CameraException(CameraError.Unsupported, "mtp.open")
        }
        val identity = mtp.deviceInfo ?: throw CameraException(CameraError.Unsupported, "mtp.info")
        val digest = z30Identity(identity.manufacturer, identity.model, identity.serialNumber)
        step(ConnectStep.Storage)
        val ids = mtp.storageIds ?: throw CameraException(CameraError.Unsupported, "mtp.cards")
        val cards = ids.filter { it and 65535 != 0 }.map { id ->
            val card = mtp.getStorageInfo(id) ?: throw CameraException(CameraError.Unsupported, "mtp.card")
            Store(epoch, id.toUInt(), card.maxCapacity.takeIf { it >= 0 }, card.freeSpace.takeIf { it >= 0 })
        }
        caps = readCaps(epoch, Backend.Mtp, identity.version, digest, cards,
            identity.operationsSupported?.toSet().orEmpty())
        cards.firstOrNull()?.let {
            handles(it, HandleScope.Root)
            caps = caps.rootRead()
        }
        return caps
    }

    override suspend fun stores() = caps.storage
    override suspend fun handles(store: Store, scope: HandleScope): List<UInt> {
        if (store !in caps.storage) throw CameraException(CameraError.StaleEpoch, "mtp.store")
        val parent = when (scope) {
            HandleScope.All -> 0
            HandleScope.Root -> -1
            is HandleScope.Children -> scope.parentHandle.toInt()
        }
        return mtp.getObjectHandles(store.id.toInt(), 0, parent)?.map { it.toUInt() }
            ?: throw CameraException(CameraError.Unsupported, "mtp.handles")
    }

    private fun objectInfo(ref: ObjectRef): android.mtp.MtpObjectInfo {
        if (ref.epoch != caps.epoch) throw CameraException(CameraError.StaleEpoch, "mtp.epoch")
        return mtp.getObjectInfo(ref.handle.toInt())?.takeIf { it.storageId.toUInt() == ref.storageId }
            ?: throw CameraException(CameraError.StaleEpoch, "mtp.object")
    }

    override suspend fun info(ref: ObjectRef): RemoteFile {
        val data = objectInfo(ref)
        val folders = mutableListOf<String>()
        val seen = mutableSetOf(ref.handle)
        var next = data.parent.toUInt()
        while (next != 0u && next != UInt.MAX_VALUE) {
            if (!seen.add(next) || seen.size > 64) throw CameraException(CameraError.InvalidFrame, "mtp.folder")
            val folder = objectInfo(ref.copy(handle = next))
            folders.add(DatasetCodec.safeName(folder.name.orEmpty()))
            next = folder.parent.toUInt()
        }
        return RemoteFile(ref, folders.asReversed().joinToString("/"), DatasetCodec.safeName(data.name.orEmpty()),
            data.format.toUShort(), data.protectionStatus != 0, data.compressedSizeLong.takeIf {
                it >= 0 && it != 0xffffffffL
            }, data.imagePixWidthLong.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt(),
            data.imagePixHeightLong.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.toInt(),
            local.z30.assistant.catalog.CameraDates.local(data.dateCreated),
            null, null, data.parent.toUInt(),local.z30.assistant.catalog.CameraDates.local(data.dateModified))
    }

    override suspend fun thumb(ref: ObjectRef): ByteArray? {
        objectInfo(ref)
        return mtp.getThumbnail(ref.handle.toInt())
    }

    override suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit): CopyResult {
        val file = info(ref)
        if (sink !is DescriptorTarget || file.format.toInt() == 0x3001 || file.size == null)
            throw CameraException(CameraError.Unsupported, "mtp.destination")
        sink.descriptor().use { fd ->
            if (!mtp.importFile(ref.handle.toInt(), fd) || fd.statSize != file.size)
                throw CameraException(CameraError.IntegrityFailed, "mtp.import")
        }
        progress(file.size)
        return CopyResult(file.size, null, true, LengthSource.Platform)
    }
    override suspend fun close() = mtp.close()
}
