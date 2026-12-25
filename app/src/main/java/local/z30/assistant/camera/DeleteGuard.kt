package local.z30.assistant.camera

import java.util.UUID
import local.z30.assistant.camera.model.*

typealias ConfirmedObject = DeleteGuard.ConfirmedObject

class DeleteGuard internal constructor(private val now: () -> Long) {
    private val deadline = now() + 60_000
    private var valid = true
    private var selection: Set<ObjectRef>? = null
    private val sent = mutableMapOf<ObjectRef, UUID>()
    @Synchronized fun cancel() { valid = false; sent.clear(); selection = null }
    @Synchronized fun confirm(refs: Set<ObjectRef>) {
        check(valid && now() < deadline && selection == null && refs.isNotEmpty())
        selection = refs.toSet()
    }
    @Synchronized internal fun authorize(snapshot: RemoteFile, current: RemoteFile): ConfirmedObject? {
        val ref = snapshot.ref
        val fingerprint = snapshot.fingerprint?.takeIf { it.isNotBlank() } ?: return null
        if (!valid || now() >= deadline || selection?.contains(ref) != true || current != snapshot ||
            snapshot.isProtected || snapshot.format.toInt() == 0x3001 ||
            ref.handle == 0u || ref.handle == UInt.MAX_VALUE || ref.storageId == UInt.MAX_VALUE ||
            ref.storageId == 0u || ref in sent) return null
        return ConfirmedObject.issue(this, ref, fingerprint, deadline).also { sent[ref] = it.nonce }
    }

    class ConfirmedObject private constructor(private val owner: DeleteGuard, val ref: ObjectRef,
        val fingerprint: String, val deadlineMillis: Long) {
        val nonce = UUID.randomUUID()
        private var used = false
        internal fun consume(): Boolean = synchronized(owner) {
            if (!owner.valid || used || owner.now() >= deadlineMillis || owner.sent[ref] != nonce) false
            else { used = true; owner.sent.remove(ref); owner.selection = owner.selection?.minus(ref); true }
        }
        companion object {
            internal fun issue(owner: DeleteGuard, ref: ObjectRef, fingerprint: String, deadline: Long) =
                ConfirmedObject(owner, ref, fingerprint, deadline)
        }
    }
}
