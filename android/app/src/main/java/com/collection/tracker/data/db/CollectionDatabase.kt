package com.collection.tracker.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [ItemEntity::class], version = 1, exportSchema = false)
abstract class CollectionDatabase : RoomDatabase() {
    abstract fun itemDao(): ItemDao

    companion object {
        fun open(context: Context): CollectionDatabase =
            Room.databaseBuilder(context.applicationContext, CollectionDatabase::class.java, "collection.db")
                .build()
    }
}
