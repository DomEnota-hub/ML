package com.domenota.medialoader.ui.model

import com.domenota.medialoader.core.database.DownloadEntity

/** Only downloader history; never used to delete or filter the shared media inventory.
 * Device-origin rows can be persisted by gallery/editor/private restoration operations.
 * Keep historical providers (including unknown legacy download providers) intact. */
internal object DownloadHistoryOrigin {
    fun admits(row: DownloadEntity): Boolean =
        !row.providerId.equals("device", ignoreCase = true) &&
            !row.id.startsWith("phone:")
}
