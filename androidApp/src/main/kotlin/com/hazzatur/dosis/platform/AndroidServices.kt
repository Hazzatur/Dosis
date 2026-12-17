package com.hazzatur.dosis.platform

import com.hazzatur.dosis.AppGraph
import com.hazzatur.dosis.BuildConfig
import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

// Owner: lead (A6). The shared UI's view of AppGraph. Built lazily (AppGraph.services): alarm and boot cold starts
// never pay for it.
class AndroidServices(private val graph: AppGraph) : AppServices {
    override val repo: DosisRepository get() = graph.repo
    override val db: AppDatabase get() = graph.db
    override val settings: SettingsStore get() = graph.settings
    override val clock: Clock get() = Clock.System
    override val zone: TimeZone get() = TimeZone.currentSystemDefault()
    override val sync: SyncUi by lazy { AndroidSyncUi(graph.sync) }
    override val reminders: ReminderHost by lazy { AndroidReminderHost(graph) }
    override val safetyCopies: SafetyCopies by lazy { AndroidSafetyCopies(graph.autoBackup) }
    override val platform: Platform = Platform(name = Platform.ANDROID, isDebug = BuildConfig.DEBUG, version = BuildConfig.VERSION_NAME)
}
