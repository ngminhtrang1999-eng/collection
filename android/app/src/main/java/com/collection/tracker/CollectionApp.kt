package com.collection.tracker

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.collection.tracker.data.CollectionRepository
import com.collection.tracker.data.CoverFiles
import com.collection.tracker.data.ImageCacheManager
import com.collection.tracker.data.SettingsStore
import com.collection.tracker.data.db.CollectionDatabase
import com.collection.tracker.core.source.SourceGateway
import com.collection.tracker.security.SecretStore
import com.collection.tracker.notifications.AppForeground
import com.collection.tracker.notifications.NotificationChannels

class CollectionApp : Application(), ImageLoaderFactory {
    lateinit var repository: CollectionRepository
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var cacheManager: ImageCacheManager
        private set
    lateinit var secrets: SecretStore
        private set
    lateinit var sourceGateway: SourceGateway
        private set

    override fun onCreate() {
        super.onCreate()
        AppForeground.register(this)
        NotificationChannels.ensure(this)
        settings = SettingsStore(this)
        cacheManager = ImageCacheManager(this)
        secrets = SecretStore(this)
        sourceGateway = SourceGateway.default()
        repository = CollectionRepository(
            db = CollectionDatabase.open(this),
            covers = CoverFiles(filesDir),
            gateway = sourceGateway,
            secrets = secrets
        )
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(50L * 1024 * 1024)
                    .build()
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.20)
                    .build()
            }
            .crossfade(false)
            .build()
}
