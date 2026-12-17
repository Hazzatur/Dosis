package com.hazzatur.dosis.shared.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.web.WebWorkerSQLiteDriver
import org.w3c.dom.Worker

/**
 * Room on the browser: the caller creates the SQLite worker (Dosis' own worker on the opfs-sahpool VFS; it must
 * own the single-tab Web Lock first). Never a destructive fallback (same rule as every platform).
 */
fun webDatabaseBuilder(worker: Worker): RoomDatabase.Builder<AppDatabase> =
    Room.databaseBuilder<AppDatabase>(AppDatabase.FILE_NAME)
        .setDriver(WebWorkerSQLiteDriver(worker))
        .addMigrations(*AppDatabase.MIGRATIONS)
