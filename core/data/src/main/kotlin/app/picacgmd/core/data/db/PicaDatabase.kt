package app.picacgmd.core.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        ViewHistory::class,
        DownloadComic::class,
        DownloadComicInfo::class,
        DownloadEp::class,
        DownloadPicture::class,
        SearchHistory::class,
        ApiCache::class,
        TagFavourite::class,
        Subscription::class,
        HistoryTombstone::class,
    ],
    version = 7,
    autoMigrations = [
        AutoMigration(from = 1, to = 2, spec = DropObsoleteFoldersSpec::class),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4, spec = DropLocalLibrarySpec::class),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6, spec = HistorySyncMigrationSpec::class),
        AutoMigration(from = 6, to = 7, spec = DropRemoteImagesSpec::class),
    ],
    exportSchema = true,
)
@TypeConverters(DownloadStatusConverters::class)
abstract class PicaDatabase : RoomDatabase() {
    abstract fun viewHistoryDao(): ViewHistoryDao
    abstract fun downloadDao(): DownloadDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun apiCacheDao(): ApiCacheDao
    abstract fun tagFavouriteDao(): TagFavouriteDao
    abstract fun subscriptionDao(): SubscriptionDao

    companion object {
        const val DATABASE_NAME: String = "pikapika.db"

        /** Keep one instance for the application lifetime. There is no destructive migration fallback. */
        fun create(context: Context): PicaDatabase =
            Room.databaseBuilder(context.applicationContext, PicaDatabase::class.java, DATABASE_NAME)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
