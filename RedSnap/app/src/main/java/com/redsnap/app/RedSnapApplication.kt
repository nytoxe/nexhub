package com.redsnap.app

import android.app.Application
import com.redsnap.app.data.GallerySaver
import com.redsnap.app.data.HistoryStore
import com.redsnap.app.data.ImageProcessor
import com.redsnap.app.data.PhotoImporter
import com.redsnap.app.data.SnapSettings
import com.redsnap.app.data.SnapchatSharer

/** Regroupe les dépendances de l'app (elles sont peu nombreuses : pas de framework d'injection). */
class RedSnapApplication : Application() {
    val processor by lazy { ImageProcessor() }
    val importer by lazy { PhotoImporter(this) }
    val history by lazy { HistoryStore(filesDir, processor) }
    val settings by lazy { SnapSettings(this) }
    val gallery by lazy { GallerySaver(this) }
    val sharer by lazy { SnapchatSharer(this) }
}
