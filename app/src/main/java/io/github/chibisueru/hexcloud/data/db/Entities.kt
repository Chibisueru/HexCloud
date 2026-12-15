package io.github.chibisueru.hexcloud.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A folder. `parentId == null` means it lives in the root ("My Drive"). */
@Entity(tableName = "folders", indices = [Index("parentId")])
data class FolderEntity(
    @PrimaryKey val id: String,
    val parentId: String?,
    val name: String,
    val createdAt: Long,
    /** Set while the folder is in the trash (also on everything inside a trashed folder). */
    val deletedAt: Long? = null,
    /** True for the items the user put in the trash directly; these are listed in the trash. */
    @ColumnInfo(defaultValue = "0") val trashedRoot: Boolean = false,
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
    /** Where it is on the server, e.g. "/Movies/Series". */
    @ColumnInfo(defaultValue = "") val path: String = "",
    /** Shared with other people, or by someone else with this user. */
    @ColumnInfo(defaultValue = "0") val shared: Boolean = false,
)

/**
 * A file on the server. [id] and [messageId] are Nextcloud's file ID (it stays the same when the
 * file is renamed or moved), [remoteId] is its path on the server, [thumbRemoteId] "fileId-etag"
 * when the server has a preview. Trashed items have IDs "t:" + their name in the server's trash.
 */
@Entity(tableName = "files", indices = [Index("folderId")])
data class FileEntity(
    @PrimaryKey val id: String,
    val folderId: String?,
    val name: String,
    val mimeType: String,
    val size: Long,
    val createdAt: Long,
    val messageId: Long,
    val remoteId: String,
    val thumbRemoteId: String? = null,
    val deletedAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val trashedRoot: Boolean = false,
    @ColumnInfo(defaultValue = "0") val starred: Boolean = false,
    /** When the file was last opened on this phone, for "Recent". Not synced. */
    val lastOpenedAt: Long? = null,
)
