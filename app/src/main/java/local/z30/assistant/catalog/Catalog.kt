package local.z30.assistant.catalog

import androidx.room.*
import java.util.UUID
import local.z30.assistant.camera.model.*
import local.z30.assistant.data.Rating

object CameraDates {
    private val full = java.time.format.DateTimeFormatter.ofPattern("uuuuMMddHHmmss",java.util.Locale.ROOT)
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)
    fun local(millis: Long,zone: java.time.ZoneId = java.time.ZoneId.systemDefault()) =
        millis.takeIf { it > 0 }?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).format(full) }

    private fun parse(value: String?): String? {
        val digits = value?.filter(Char::isDigit)?.take(14) ?: return null
        return runCatching {
            if (digits.length == 8) java.time.LocalDate.parse(digits,java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
            else java.time.LocalDateTime.parse(digits,full)
            digits.takeUnless { it.startsWith("0000") }
        }.getOrNull()
    }
    // Eight digits can group a day but cannot prove simultaneous exposures.
    fun stamp(capture: String?,modified: String?) = parse(capture) ?: parse(modified)?.take(8).orEmpty()
}

enum class Kind(val label: String) { JPEG("JPEG"), NEF("NEF"), VIDEO("视频") }

@Entity(tableName = "media")
data class MediaEntry(
    @PrimaryKey val key: String, val epoch: String, val device: String?, val storage: Long,
    val handle: Long, val directory: String, val name: String, val stamp: String,
    val kind: Kind, val size: Long?, val width: Int?, val height: Int?, val protectedFile: Boolean,
    val fingerprint: String?, val format: Int
) {
    fun ref() = ObjectRef(UUID.fromString(epoch), storage.toUInt(), handle.toUInt())
    fun day() = stamp.take(8).takeIf { it.length == 8 && it.all(Char::isDigit) }?.let {
        it.take(4) + "-" + it.substring(4,6) + "-" + it.takeLast(2)
    } ?: "日期未知"
    fun ratingKey() = fingerprint ?: key

    companion object {
        fun from(device: String?, file: RemoteFile): MediaEntry? {
            val r = file.ref
            val code = file.format.toInt()
            if (code == 0x3001 || r.handle == 0u || r.handle == UInt.MAX_VALUE) return null
            val kind = when (file.name.substringAfterLast('.').uppercase()) {
                "JPG", "JPEG" -> Kind.JPEG
                "NEF" -> Kind.NEF
                "MOV", "MP4", "AVI" -> Kind.VIDEO
                else -> when (code) {
                    0x3801 -> Kind.JPEG
                    0xb103 -> Kind.NEF
                    0x300d, 0xb982 -> Kind.VIDEO
                    else -> return null
                }
            }
            val stamp = CameraDates.stamp(file.captureTimeRaw,file.modifiedRaw)
            val stable = file.fingerprint?.takeIf { !device.isNullOrBlank() && it.isNotBlank() }?.let { "$device:$it" }
            val key = "$r:$stamp:${file.directory}/${file.name}:${file.size}"
            return MediaEntry(key, r.epoch.toString(), device, r.storageId.toLong(), r.handle.toLong(),
                file.directory, file.name, stamp, kind, file.size, file.width, file.height,
                file.isProtected, stable, code)
        }
    }
}

@Dao
interface CatalogDao {
    @Query("SELECT * FROM media") suspend fun cached(): List<MediaEntry>
    @Query("DELETE FROM media") suspend fun clear()
    @Upsert suspend fun put(files: List<MediaEntry>)
    @Transaction suspend fun replace(files: List<MediaEntry>) { clear(); put(files) }
}

data class Filter(val kind: Kind? = null, val favorite: Boolean = false, val stars: Int = 0)
data class Group(val files: List<MediaEntry>) {
    val cover get() = files.first()
    val key get() = cover.key
    fun expand(kind: Kind?) = if (files.size == 1 || kind == null) files else files.filter { it.kind == kind }
}

object PairResolver {
    fun selected(groups: List<Group>, keys: List<String>): List<Group> {
        val order = keys.withIndex().associate { it.value to it.index }
        return groups.mapNotNull { g ->
            g.files.filter { it.key in order }.takeIf { it.isNotEmpty() }?.let(::Group)
        }.sortedBy { g -> g.files.minOf { order.getValue(it.key) } }
    }

    private data class Identity(val epoch: String, val storage: Long, val dir: String, val stem: String, val time: String)
    fun groups(files: List<MediaEntry>, filter: Filter = Filter(), ratings: Map<String, Rating> = emptyMap()): List<Group> {
        fun visible(f: MediaEntry): Boolean {
            val r = ratings[f.ratingKey()]
            return (filter.kind == null || filter.kind == f.kind) && (!filter.favorite || r?.favorite == true) &&
                (r?.stars ?: 0) >= filter.stars
        }
        return files.groupBy { f ->
            Identity(f.epoch, f.storage, f.directory, f.name.substringBeforeLast('.').uppercase(), f.stamp)
        }.values.flatMap { candidates ->
            val photos = candidates.filter { it.kind != Kind.VIDEO }
            if (photos.size == 2 && photos.first().stamp.length == 14 && photos.first().kind != photos.last().kind)
                listOf(Group(photos.sortedBy { it.kind })) + candidates.filter { it.kind == Kind.VIDEO }.map { Group(listOf(it)) }
            else candidates.map { Group(listOf(it)) }
        }.mapNotNull { group ->
            group.files.filter(::visible).takeIf { it.isNotEmpty() }?.let(::Group)
        }.sortedWith(compareByDescending<Group> { it.cover.stamp }.thenBy { it.key })
    }
}
