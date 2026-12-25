package local.z30.assistant.transfer

// Never create a replacement for a task which may already own a public URI.
interface PublicationTarget {
    fun create(): String
    fun write(uri: String)
    fun hash(uri: String): String
    fun finish(uri: String)
}

object Publication {
    suspend fun publish(intent: TransferTask, target: PublicationTarget,
                        record: suspend (TransferTask) -> Unit) {
        check(intent.phase == Phase.Publishing && intent.uri == null && intent.outputHash != null)
        val registered = intent.copy(uri = target.create())
        record(registered)
        target.write(checkNotNull(registered.uri))
        check(reconcile(registered, target, record))
    }

    suspend fun reconcile(task: TransferTask, target: PublicationTarget,
                          record: suspend (TransferTask) -> Unit): Boolean {
        if (task.phase == Phase.Done) return true
        require(task.phase == Phase.Publishing || task.phase == Phase.NeedsReview)
        val uri = task.uri ?: return false
        if (task.outputHash == null || target.hash(uri) != task.outputHash) return false
        target.finish(uri)
        record(task.copy(verification = task.verification + " · 已回读输出 SHA-256").next(Phase.Done))
        return true
    }
}
