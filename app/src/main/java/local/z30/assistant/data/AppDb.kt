package local.z30.assistant.data

import androidx.room.*
import local.z30.assistant.catalog.*
import local.z30.assistant.transfer.TransferTask
import local.z30.assistant.transfer.TransferDao

@Entity(tableName = "ratings")
data class Rating(
    @PrimaryKey val fingerprint: String,
    val favorite: Boolean = false,
    val stars: Int = 0
) {
    init {
        require(fingerprint.isNotBlank())
        require(stars in 0..5)
    }
}

@Dao
interface RatingDao {
    @Query("SELECT * FROM ratings") fun observe(): kotlinx.coroutines.flow.Flow<List<Rating>>
    @Query("SELECT * FROM ratings WHERE fingerprint = :fingerprint")
    suspend fun find(fingerprint: String): Rating?

    @Upsert
    suspend fun save(rating: Rating)
}

@Database(entities = [Rating::class, MediaEntry::class, TransferTask::class], version = 1, exportSchema = true)
abstract class AppDb : RoomDatabase() {
    abstract fun catalog(): CatalogDao
    abstract fun tasks(): TransferDao
    abstract fun ratings(): RatingDao
}
