package io.github.chibisueru.hexcloud.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [FolderEntity::class, FileEntity::class, TransferEntity::class],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): DriveDao
    abstract fun transfers(): TransferDao

    companion object {
        /** v7: a download can be a .zip of several items. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `transfers` ADD COLUMN `archive` TEXT")
            }
        }

        /** v6: folders know whether they're shared. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `folders` ADD COLUMN `shared` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v5 (Nextcloud): folders know their server path. The drive itself is reloaded from the server. */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `folders` ADD COLUMN `path` TEXT NOT NULL DEFAULT ''")
                // What's there came from Telegram (the app before Nextcloud).
                db.execSQL("DELETE FROM `files`")
                db.execSQL("DELETE FROM `folders`")
                db.execSQL("DELETE FROM `transfers`")
            }
        }

        /** v4 adds trash, favorites and "recently opened". */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("folders", "files")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `deletedAt` INTEGER")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `trashedRoot` INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `starred` INTEGER NOT NULL DEFAULT 0")
                }
                db.execSQL("ALTER TABLE `files` ADD COLUMN `lastOpenedAt` INTEGER")
            }
        }

        /** v3 adds the transfer queue; the drive index is kept. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `transfers` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `upload` INTEGER NOT NULL, " +
                        "`name` TEXT NOT NULL, `mimeType` TEXT NOT NULL, `size` INTEGER NOT NULL, " +
                        "`sourceUri` TEXT, `folderId` TEXT, `fileId` TEXT, `state` TEXT NOT NULL, " +
                        "`progress` REAL NOT NULL, `error` TEXT, `createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transfers_state` ON `transfers` (`state`)")
            }
        }
    }
}
