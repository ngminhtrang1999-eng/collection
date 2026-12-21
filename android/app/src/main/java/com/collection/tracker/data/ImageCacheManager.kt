package com.collection.tracker.data

import android.content.Context
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import java.io.File

/** Cache ảnh bìa Coil nằm riêng trong `cacheDir/image_cache`, trần 50 MB. */
class ImageCacheManager(context: Context) {
    private val appContext = context.applicationContext

    fun sizeBytes(): Long {
        val root = cacheRoot() ?: return 0L
        if (!root.exists()) return 0L
        return root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clear() {
        val loader = Coil.imageLoader(appContext)
        loader.diskCache?.clear()
        loader.memoryCache?.clear()
        cacheRoot()?.deleteRecursively()
    }

    private fun cacheRoot(): File? =
        appContext.cacheDir.resolve("image_cache").takeIf { it.exists() }
}
