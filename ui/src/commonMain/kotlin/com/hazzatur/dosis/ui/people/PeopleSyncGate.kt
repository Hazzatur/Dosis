package com.hazzatur.dosis.ui.people

import androidx.compose.runtime.Composable
import com.hazzatur.dosis.platform.AppServices
import com.hazzatur.dosis.sync.PeopleSupport
import com.hazzatur.dosis.sync.PeopleSupportDialog
import com.hazzatur.dosis.sync.checkAddPerson
import com.hazzatur.dosis.sync.peopleSync
import kotlinx.coroutines.CancellationException

/** U1's only sync touchpoint: Y's PeopleSync API (plan §4.4/§4.6). */
typealias AddPersonSupport = PeopleSupport

internal fun AppServices.syncConfigured(): Boolean = sync?.status?.value?.configured == true
internal suspend fun AppServices.addPersonSupport(): AddPersonSupport = checkAddPerson(this)
internal suspend fun AppServices.fullPullDone(): Boolean = try {
    sync?.peopleSync()?.fullPullV7Done() ?: true
} catch (e: CancellationException) { throw e } catch (_: Throwable) { false }

@Composable
internal fun AddPersonRefusal(result: AddPersonSupport, onDismiss: () -> Unit) = PeopleSupportDialog(result, onDismiss)
