package com.collection.tracker

import android.app.Application
import com.collection.tracker.data.CollectionRepository
import com.collection.tracker.data.CoverFiles
import com.collection.tracker.data.db.CollectionDatabase

class CollectionApp : Application() {
    lateinit var repository: CollectionRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = CollectionRepository(
            db = CollectionDatabase.open(this),
            covers = CoverFiles(filesDir)
        )
    }
}
