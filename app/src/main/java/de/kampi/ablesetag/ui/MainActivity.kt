/*
 * Ablesetag – Zähler ablesen & protokollieren
 * Copyright (C) 2027 Daniel Kampert
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version. See LICENSE for details.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package de.kampi.ablesetag.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.ElectricMeter
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.domain.ReminderInterval
import de.kampi.ablesetag.ui.screens.AboutScreen
import de.kampi.ablesetag.ui.screens.CaptureScreen
import de.kampi.ablesetag.ui.screens.HistoryScreen
import de.kampi.ablesetag.ui.screens.HomeAssistantScreen
import de.kampi.ablesetag.ui.screens.LicenseScreen
import de.kampi.ablesetag.ui.screens.MeterEditScreen
import de.kampi.ablesetag.ui.screens.MetersScreen
import de.kampi.ablesetag.ui.screens.OverviewScreen
import de.kampi.ablesetag.ui.screens.ReadingScreen
import de.kampi.ablesetag.ui.screens.SettingsScreen
import de.kampi.ablesetag.ui.screens.SyncScreen
import de.kampi.ablesetag.ui.theme.AblesetagTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val SYNC_ROUTE = "settings/sync"
private const val HA_ROUTE = "settings/homeassistant"
private const val ABOUT_ROUTE = "settings/about"
private const val LICENSE_ROUTE = "settings/about/license"
private const val NEW = "new"
private const val PAST = "past"

private enum class Tab(val route: String, @StringRes val label: Int, val icon: ImageVector) {
    OVERVIEW("overview", R.string.tab_overview, Icons.Filled.Home),
    HISTORY("history", R.string.tab_history, Icons.Filled.BarChart),
    METERS("meters", R.string.tab_meters, Icons.Filled.ElectricMeter),
    SETTINGS("settings", R.string.tab_settings, Icons.Filled.Settings),
}

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        askForNotifications()
        setContent { AblesetagTheme { AppRoot(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Reminders need the notification permission on Android 13+; the system asks at most twice. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        lifecycleScope.launch {
            if (Graph.settings.reminder.first().interval != ReminderInterval.OFF) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** The action of the reminder opens the camera right away. */
    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra(EXTRA_CAPTURE)?.let {
            intent.removeExtra(EXTRA_CAPTURE)
            vm.captureRequest.value = it
        }
    }

    companion object {
        const val EXTRA_CAPTURE = "capture_meter"
    }
}

@Composable
private fun AppRoot(vm: AppViewModel) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val state by vm.state.collectAsStateWithLifecycle()
    val request by vm.captureRequest.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.imePadding()) },
        bottomBar = {
            // The camera and the entry of a reading need the whole screen
            if (route?.startsWith("capture/") == true || route?.startsWith("reading/") == true) return@Scaffold
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = route == tab.route || route?.startsWith(tab.route + "/") == true,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.label), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
        },
    ) { padding ->
        val s = state
        if (s == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else {
            LaunchedEffect(request) {
                request?.let { id ->
                    vm.captureRequest.value = null
                    if (s.meter(id) != null) {
                        vm.photo.value = null
                        nav.navigate("capture/$id") { launchSingleTop = true }
                    }
                }
            }
            Screens(vm, s, nav, Modifier.padding(padding).consumeWindowInsets(padding).imePadding())
        }
    }
}

@Composable
private fun Screens(vm: AppViewModel, s: AppState, nav: NavHostController, modifier: Modifier) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    val webDav by vm.webDav.collectAsStateWithLifecycle()
    val webDavStatus by vm.webDavStatus.collectAsStateWithLifecycle()
    val ha by vm.homeAssistant.collectAsStateWithLifecycle()
    val haStatus by vm.homeAssistantStatus.collectAsStateWithLifecycle()
    val back: () -> Unit = { nav.popBackStack() }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { it?.let(vm::exportCsv) }

    NavHost(nav, startDestination = Tab.OVERVIEW.route, modifier = modifier) {
        composable(Tab.OVERVIEW.route) {
            OverviewScreen(
                s,
                onCapture = { vm.photo.value = null; nav.navigate("capture/${it.id}") },
                onType = { nav.navigate("reading/${it.id}/$NEW") },
                onAddMeter = { nav.navigate("meters/$NEW") },
            )
        }
        composable(Tab.HISTORY.route) {
            HistoryScreen(s, onOpen = { nav.navigate("reading/${it.meterId}/${it.id}") }, onPast = { nav.navigate("reading/${it.id}/$PAST") }, onExport = { csv.launch("zaehlerstaende.csv") })
        }
        composable(Tab.METERS.route) {
            MetersScreen(s, onOpen = { nav.navigate("meters/${it.id}") }, onAdd = { nav.navigate("meters/$NEW") })
        }
        composable("meters/{id}") { entry ->
            val id = entry.arguments?.getString("id")
            val name = stringResource(R.string.meter_electricity)
            val meter = remember(id) { if (id == NEW) Meter(MeterRepository.newId(), name) else s.meter(id.orEmpty()) } ?: return@composable
            MeterEditScreen(
                meter, isNew = id == NEW, busy = busy, findSensors = if (ha.isConfigured) vm::findSensors else null,
                onSave = { vm.saveMeter(it); back() }, onDelete = { vm.deleteMeter(meter.id); back() }, onBack = back,
            )
        }
        composable("capture/{meter}") { entry ->
            val meter = s.meter(entry.arguments?.getString("meter").orEmpty()) ?: return@composable
            val photo by vm.photo.collectAsStateWithLifecycle()
            val close = { nav.popBackStack(); vm.photo.value = null }
            if (photo == null) {
                CaptureScreen(vm, s, meter, onBack = { close() })
            } else {
                BackHandler { vm.photo.value = null }
                ReadingScreen(
                    s, meter, stored = null, photo = photo,
                    onSave = { r, b -> vm.saveReading(r, b); close() }, onDelete = {},
                    onRetake = { vm.photo.value = null }, onBack = { vm.photo.value = null },
                )
            }
        }
        composable("reading/{meter}/{id}") { entry ->
            val meter = s.meter(entry.arguments?.getString("meter").orEmpty()) ?: return@composable
            val id = entry.arguments?.getString("id")
            val stored = s.data.readings.firstOrNull { it.id == id }
            if (stored == null && id != NEW && id != PAST) return@composable
            ReadingScreen(
                s, meter, stored, photo = null, past = id == PAST,
                onSave = { r, b -> vm.saveReading(r, b); back() }, onDelete = { vm.deleteReading(it); back() },
                onRetake = {}, onBack = back,
            )
        }
        composable(Tab.SETTINGS.route) {
            SettingsScreen(
                s.reminder, vm::saveReminder, webDav, ha,
                openSync = { nav.navigate(SYNC_ROUTE) }, openHomeAssistant = { nav.navigate(HA_ROUTE) }, openAbout = { nav.navigate(ABOUT_ROUTE) },
            )
        }
        composable(SYNC_ROUTE) {
            val check by vm.webDavCheck.collectAsStateWithLifecycle()
            SyncScreen(
                webDav, webDavStatus, check, busy, { c, p -> vm.saveWebDav(c, p) }, { c, p -> vm.testWebDav(c, p) }, { vm.syncNow() },
                { vm.exportBackup(it) }, { vm.importBackup(it) }, back,
            )
        }
        composable(HA_ROUTE) {
            val check by vm.homeAssistantCheck.collectAsStateWithLifecycle()
            val sent by vm.sentMeters.collectAsStateWithLifecycle()
            // Again after every sync, new meters appear then
            LaunchedEffect(ha, haStatus.time) { if (ha.isConfigured && ha.publish) vm.findSentMeters() }
            HomeAssistantScreen(ha, haStatus, check, s.data.meters, sent, busy, { c, t -> vm.saveHomeAssistant(c, t) }, { c, t -> vm.testHomeAssistant(c, t) }, { vm.syncNow() }, back)
        }
        composable(ABOUT_ROUTE) { AboutScreen(back, openLicense = { nav.navigate(LICENSE_ROUTE) }) }
        composable(LICENSE_ROUTE) { LicenseScreen(back) }
    }
}
