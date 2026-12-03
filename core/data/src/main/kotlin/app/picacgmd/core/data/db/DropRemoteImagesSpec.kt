package app.picacgmd.core.data.db

import androidx.room.DeleteTable
import androidx.room.migration.AutoMigrationSpec

@DeleteTable(tableName = "remote_images")
class DropRemoteImagesSpec : AutoMigrationSpec
