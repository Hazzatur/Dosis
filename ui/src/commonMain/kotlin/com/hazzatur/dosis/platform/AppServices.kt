package com.hazzatur.dosis.platform

import androidx.compose.runtime.staticCompositionLocalOf
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * Everything the shared screens need from the app that hosts them. One instance per process, built lazily by the
 * host (Android: `AndroidServices` over `AppGraph`; desktop/web: their own). ViewModels take it as a constructor
 * argument: `viewModel { TodayViewModel(LocalServices.current) }`.
 */
interface AppServices {
    val repo: DosisRepository
    val db: AppDatabase
    val settings: SettingsStore

    /** Wall clock. Tests pass a fixed one. */
    val clock: Clock

    /** The device's current time zone; read it every time (it can change while the app runs). Never "SYSTEM". */
    val zone: TimeZone

    /** Sync with the user's server, or null where this build has none. */
    val sync: SyncUi?
    val reminders: ReminderHost
    val safetyCopies: SafetyCopies
    val platform: Platform
}

val LocalServices = staticCompositionLocalOf<AppServices> { error("LocalServices is not provided (MainActivity / DosisRoot)") }
