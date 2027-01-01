package org.openpagesync.app

import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Glue between the where-to-read screen and the system. Refreshes on resume (access may have been granted). */
@Composable
fun WhereToReadRoute(vm: WhereToReadViewModel, onBack: () -> Unit, onScanToRead: (bookId: String, bookMs: Long) -> Unit) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refresh() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val actions = remember {
        WhereToReadActions(
            onBack = onBack,
            onOpenListenerSettings = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
            onRefresh = vm::refresh,
            onUseExternal = vm::useAnotherPlayer,
            onUseBuiltIn = vm::useBuiltIn,
            onPickSession = vm::pickSession,
            onEditPageCount = vm::editPageCount,
            onDismissPageDialog = vm::dismissPageDialog,
            onSavePageCount = vm::savePageCount,
            onScanToRead = { vm.scanTarget()?.let { (id, ms) -> onScanToRead(id, ms) } },
        )
    }
    WhereToReadScreen(state, actions)
}
