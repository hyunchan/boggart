package io.github.hyunchan.boggart.sample

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import io.github.hyunchan.boggart.room.withBoggart
import kotlinx.coroutines.flow.Flow

/** 별표한 할 일. 서버에는 없는 앱 안의 상태라 Room에 둔다. */
@Entity(tableName = "star")
data class Star(
    @PrimaryKey @ColumnInfo(name = "todo_id") val todoId: Int,
    @ColumnInfo(name = "starred_at") val starredAt: Long,
)

@Dao
interface StarDao {
    @Query("SELECT todo_id FROM star")
    fun starredIds(): Flow<List<Int>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun star(star: Star)

    @Query("DELETE FROM star WHERE todo_id = :todoId")
    suspend fun unstar(todoId: Int)
}

/**
 * Room 예시. 만드는 자리에서 `withBoggart()`로 등록하면 원격 제어에서 "sample.db"(파일 이름)로 보인다.
 * `curl localhost:8765/db`로 테이블을, `curl -X POST localhost:8765/db/sample.db/query -d '{"sql":"SELECT * FROM star"}'`로 별표를 본다.
 * release는 boggart-noop의 같은 함수가 아무것도 하지 않는다.
 */
@Database(entities = [Star::class], version = 1, exportSchema = false)
abstract class SampleDatabase : RoomDatabase() {
    abstract fun stars(): StarDao

    companion object {
        @Volatile
        private var instance: SampleDatabase? = null

        fun get(context: Context): SampleDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, SampleDatabase::class.java, "sample.db")
                .build()
                .withBoggart()
                .also { instance = it }
        }
    }
}
