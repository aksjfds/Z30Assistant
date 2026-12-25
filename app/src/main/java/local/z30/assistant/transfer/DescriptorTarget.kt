package local.z30.assistant.transfer

import android.os.ParcelFileDescriptor

abstract class DescriptorTarget : OutputTarget() {
    protected abstract fun openDescriptor(): ParcelFileDescriptor
    fun descriptor(): ParcelFileDescriptor {
        claim()
        return openDescriptor()
    }
}
