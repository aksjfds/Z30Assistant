package local.z30.assistant.data

import androidx.room.*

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
    @Query("SELECT * FROM ratings WHERE fingerprint = :fingerprint")
    suspend fun find(fingerprint: String): Rating?

    @Upsert
    suspend fun save(rating: Rating)
}

@Database(entities = [Rating::class], version = 1, exportSchema = true)
abstract class AppDb : RoomDatabase() {
    abstract fun ratings(): RatingDao
}
