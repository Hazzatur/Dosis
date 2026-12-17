package com.hazzatur.dosis.web

import com.hazzatur.dosis.data.SettingsStore
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.platform.Platform
import com.hazzatur.dosis.platform.SafetyCopies
import com.hazzatur.dosis.platform.SyncUi
import com.hazzatur.dosis.shared.db.AppDatabase
import com.hazzatur.dosis.shared.repo.DosisRepository
import com.hazzatur.dosis.shared.time.currentZone
import com.hazzatur.dosis.sync.CommonSyncController
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.TimeZone
import org.w3c.dom.Worker
import kotlin.time.Clock

/**
 * The shared UI's view of the web app: one instance per page, built by [Boot] after the tab owns the Web Lock, the
 * database opened and the device id was resolved ([WebSync.resolveDeviceId]). Settings: the one localStorage
 * DataStore ([WebSettingsDataStore]). Call [start] once.
 */
class WebServices(
    override val db: AppDatabase,
    val worker: Worker,
    override val settings: SettingsStore,
    deviceId: String,
    val scope: CoroutineScope,
) : AppServices {
    override val clock: Clock = Clock.System

    /** The browser's IANA zone (never "SYSTEM"; UTC when the browser hides it). Read every time: it can change. */
    override val zone: TimeZone get() = runCatching { TimeZone.of(currentZone().id) }.getOrDefault(TimeZone.UTC)

    val syncController: CommonSyncController = WebSync.controller(settings, repo = { repo }, reminders = { engine }, scope = scope)

    override val repo: DosisRepository = DosisRepository(
        db = db,
        deviceId = deviceId,
        clock = clock,
        onRemindersChanged = { engine.reconcile() },
        onLocalChange = { syncController.requestSoon() },
    ).also {
        // v0.7: which people ring in THIS browser (plan §5.1; fails open to everyone).
        WebAlertPlan.wireRingScope(it, settings) { syncController.isConnected() }
    }

    private val alertPlan = WebAlertPlan(repo, db, settings, sync = { syncController })

    val engine: WebReminderEngine = WebReminderEngine(scope = scope, clock = clock, db = db, plan = alertPlan)

    override val reminders: WebReminderEngine get() = engine
    override val sync: SyncUi get() = syncController
    override val safetyCopies: SafetyCopies = WebSafetyCopies(db, clock)
    override val platform: Platform = Platform(name = Platform.WEB, isDebug = false)

    fun start() {
        engine.start()
        WebSync.start(syncController)
    }
}
