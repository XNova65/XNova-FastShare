package com.fastshare.android

import androidx.compose.runtime.collectAsState
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.Color
import com.fastshare.android.model.UiState
import com.fastshare.android.network.Pairing
import com.fastshare.android.network.TrustedDevice
import com.fastshare.android.network.PcLockClient
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay

/** My devices, Add a device, and background settings. */
@Composable
fun SettingsScreen(state: UiState, controller: TransferController, onClose: () -> Unit, atLocation: Boolean = false) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    var removing by remember { mutableStateOf<TrustedDevice?>(null) }
    // Pull from PC: browsing a paired PC's shared folders takes over this screen until Back.
    var browsing by remember { mutableStateOf<TrustedDevice?>(null) }
    // Lock this PC: which PC is being asked (by fingerprint), and where the answer shows.
    var locking by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    browsing?.let { device ->
        PcFoldersScreen(state, controller, device, onClose = { browsing = null })
        return
    }
    // Opening this screen allows new pairings, even under Only my devices.
    DisposableEffect(Unit) {
        controller.pairingOpen = true
        onDispose { controller.pairingOpen = false }
    }
    LaunchedEffect(Unit) {
        while (true) {
            controller.findNearbyReceivers()
            delay(4_000)
        }
    }
    val power = context.getSystemService(PowerManager::class.java)
    var unrestricted by remember { mutableStateOf(power.isIgnoringBatteryOptimizations(context.packageName)) }
    val colors = MaterialTheme.colorScheme
    // Same backdrop as the main screen, so this reads as another sheet of glass, not a new app.
    BackdropLayer()
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).contentColumn(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose) { Text("Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }

        ThisPhoneSection(state, controller)

        Section("My devices", "Files from these arrive without asking. Remove one at any time.") {
            if (state.trustedDevices.isEmpty()) {
                Text("No devices yet. Add one below.", color = colors.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
            }
            state.trustedDevices.forEach { device ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(device.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Accepts automatically", color = successTone(), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    // Only a PC that is here right now can be browsed: a phone has no shared folders, and an absent PC cannot answer.
                    if (state.nearbyReceivers.firstOrNull { it.certificateFingerprint == device.fingerprint }?.isPhone == false) {
                        FilledTonalButton(onClick = { browsing = device }) { Text("Files") }
                        Spacer(Modifier.width(8.dp))
                    }
                    FilledTonalButton(onClick = { removing = device }) { Text("Remove") }
                }
                // Lock this PC: any paired PC, here or not; one that isn't here says so.
                val live = state.nearbyReceivers.firstOrNull { it.certificateFingerprint == device.fingerprint }
                if (device.platform != "android" && live?.isPhone != true) {
                    LockPcRow(device, locking = locking == device.fingerprint) {
                        locking = device.fingerprint
                        scope.launch {
                            val outcome = withContext(Dispatchers.IO) {
                                PcLockClient.lock(live?.address ?: device.address, live?.port ?: device.port, device.fingerprint)
                            }
                            AppLog.i("Lock this PC: $outcome")
                            locking = null
                            val (line, detail) = PcLockClient.message(outcome, device.name)
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(if (detail == null) line else "$line\n$detail")
                        }
                    }
                }
            }
        }

        val blockList = remember { com.fastshare.android.network.BlockList.get(context) }
        val blocked by blockList.devices.collectAsState()
        if (blocked.isNotEmpty()) {
            Section("Blocked devices", "These can't send you anything. Remove one to let it ask again.") {
                blocked.forEach { device ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(device.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        FilledTonalButton(onClick = { blockList.unblock(device.fingerprint) }) { Text("Remove") }
                    }
                }
            }
        }

        val pairable = state.nearbyReceivers.filter { peer -> state.trustedDevices.none { it.fingerprint == peer.certificateFingerprint } }
        Section("Add a device", state.pairingStatus ?: "Open FastShare on the other device, on the same Wi-Fi. It appears here.") {
            if (pairable.isEmpty()) {
                Text("Looking…", color = colors.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
            }
            pairable.forEach { peer ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(peer.displayName, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Button(onClick = { controller.pair(peer) }, enabled = !state.pairingBusy) { Text(if (state.pairingBusy) "Pairing…" else "Pair") }
                }
            }
        }

        Section("Receiving", null) {
            SwitchRow("Receive in the background", "Your devices can send to this phone even when FastShare is closed. It sleeps until something connects.",
                state.backgroundEnabled, controller::setBackgroundEnabled)
            SpeedChoice(state.linkMode, controller::setLinkMode)
            SwitchRow("Use Bluetooth when there's no shared Wi-Fi",
                "Finds your paired PC over Bluetooth, then sends over a fast direct link. Listening uses very little battery.",
                state.useBluetooth, controller::setUseBluetooth)
            var overlay by remember { mutableStateOf(OverlayCard.allowed(context)) }
            LaunchedEffect(Unit) { while (true) { overlay = OverlayCard.allowed(context); kotlinx.coroutines.delay(1_000) } }
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Show arrivals over other apps", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(if (overlay) "On. A liquid bar fills at the top of any app while files arrive." else "A liquid bar fills at the top of any app while files arrive.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
                if (overlay) Text("On", color = successTone(), fontWeight = FontWeight.SemiBold)
                else FilledTonalButton(onClick = { runCatching { context.startActivity(OverlayCard.permissionIntent(context)) } }) { Text("Allow") }
            }
            if (overlay) {
                var usage by remember { mutableStateOf(com.fastshare.android.receive.HomeDetector.hasUsageAccess(context)) }
                LaunchedEffect(Unit) { while (true) { usage = com.fastshare.android.receive.HomeDetector.hasUsageAccess(context); kotlinx.coroutines.delay(1_000) } }
                // From Android 13 an app installed outside a store can't be given Usage access until "restricted settings" are
                // allowed for it in App info. Say how, step by step (Penpot 32 · B); "Not now" leaves the plain Allow button.
                var notNow by rememberSaveable { mutableStateOf(false) }
                val restricted = remember { com.fastshare.android.receive.HomeDetector.restrictedSettingsApply(context) }
                if (!usage && !notNow && restricted) UsageAccessSteps(
                    onOpenAppInfo = {
                        runCatching {
                            context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    },
                    onOpenUsageAccess = { runCatching { context.startActivity(com.fastshare.android.receive.HomeDetector.usageAccessIntent(context)) } },
                    onNotNow = { notNow = true },
                ) else Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Full effect on the home screen", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text(if (usage) "On. With no app open, files develop on screen as they arrive." else
                            "With no app open, files develop on screen as they arrive. Needs Usage access, only to tell the home screen from apps.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                    if (usage) Text("On", color = successTone(), fontWeight = FontWeight.SemiBold)
                    else FilledTonalButton(onClick = { runCatching { context.startActivity(com.fastshare.android.receive.HomeDetector.usageAccessIntent(context)) } }) { Text("Allow") }
                }
                var receivedCard by remember { mutableStateOf(com.fastshare.android.receive.ReceivedDropCard.enabled(context)) }
                SwitchRow("Show a card when files arrive", "Over other apps, a card drops in from the top with Open and Share once files are saved.",
                    receivedCard) { receivedCard = it; com.fastshare.android.receive.ReceivedDropCard.setEnabled(context, it) }
            }
            SwitchRow("Only my devices", "Refuse files from anything that isn't paired, without asking.",
                state.onlyMyDevices, controller::setOnlyMyDevices)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) AddTileRow()
            if (state.backgroundEnabled && !unrestricted) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Let it run reliably", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Text("Some phones close background apps. This keeps FastShare from being closed; it still sleeps when idle.", color = colors.onSurfaceVariant, fontSize = 13.sp)
                    }
                    FilledTonalButton(onClick = {
                        @SuppressLint("BatteryLife")
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                        runCatching { context.startActivity(intent) }
                        unrestricted = power.isIgnoringBatteryOptimizations(context.packageName)
                    }) { Text("Allow") }
                }
            }
        }
        PrivacySection(state, controller, atLocation)
        WallpaperSection()
        DoubleSnapSection()
        com.fastshare.android.update.UpdatesSection()
        AboutSection()
        Spacer(Modifier.heightIn(min = 24.dp))
    }
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
        SnackbarHost(snackbar)
    }

    removing?.let { device ->
        AlertDialog(
            containerColor = Color(0xFF1C1F29), titleContentColor = Color.White, textContentColor = Color(0xD9FFFFFF),
            onDismissRequest = { removing = null },
            title = { Text("Remove ${device.name}?") },
            text = { Text("It will need your approval to send files again. If it's nearby now, it forgets this phone too.") },
            confirmButton = { TextButton(onClick = { controller.unpair(device); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Keep") } },
        )
    }
}

/** "Lock this PC — Locks Windows right now", under a paired PC in My devices. */
@Composable
private fun LockPcRow(device: TrustedDevice, locking: Boolean, onLock: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 12.dp)) {
            Text("Lock this PC", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Locks Windows right now", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        FilledTonalButton(onClick = onLock, enabled = !locking,
            modifier = Modifier.semantics { contentDescription = "Lock ${device.name}" }) {
            Text(if (locking) "Locking…" else "Lock")
        }
    }
}

/** Asks Android to put the FastShare tile in Quick Settings; the person confirms it there. */
@androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AddTileRow() {
    val context = LocalContext.current
    var added by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Add the FastShare tile", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Choose who can send to this phone from Quick Settings.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        if (added) Text("Added", color = successTone(), fontWeight = FontWeight.SemiBold)
        else FilledTonalButton(onClick = {
            runCatching {
                context.getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
                    ReceiveTileService.component(context), "FastShare",
                    android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_stat_fastshare), context.mainExecutor,
                ) { result ->
                    added = result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ||
                        result == android.app.StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED
                }
            }.onFailure { AppLog.w("Couldn't ask to add the tile", it) }
        }) { Text("Add") }
    }
}

/** Both devices show the same code. The user checks they match before either saves the pairing. */
@Composable
fun PairingDialog(request: Pairing.Request?, onAnswer: (Boolean) -> Unit) {
    request ?: return
    AlertDialog(
        containerColor = Color(0xFF1C1F29), titleContentColor = Color.White, textContentColor = Color(0xD9FFFFFF),
        onDismissRequest = { onAnswer(false) },
        title = { Text("Pair with ${request.peerName}?") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${request.code.take(3)} ${request.code.drop(3)}", fontSize = 40.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Text("Check that the same code shows on ${request.peerName}. Once paired, its files arrive without asking.", textAlign = TextAlign.Center)
            }
        },
        confirmButton = { TextButton(onClick = { onAnswer(true) }) { Text("Pair") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Cancel") } },
    )
}

@Composable
internal fun Section(title: String?, subtitle: String?, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        title?.let { Text(it, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
        subtitle?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp) }
        Spacer(Modifier.width(1.dp).heightIn(min = 4.dp))
        content()
    }
}

/** Auto / Fastest / Wi-Fi only, as a glass segmented control with the current choice explained. */
@Composable
private fun SpeedChoice(current: com.fastshare.android.model.LinkMode, onChoose: (com.fastshare.android.model.LinkMode) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("How files travel", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0x1FFFFFFF)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            com.fastshare.android.model.LinkMode.entries.forEach { mode ->
                val selected = mode == current
                val fill by androidx.compose.animation.animateColorAsState(if (selected) Color.White else Color.Transparent, label = "segment")
                val ink by androidx.compose.animation.animateColorAsState(if (selected) Color(0xFF101318) else Color(0xD9FFFFFF), label = "segmentText")
                Box(
                    Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(18.dp)).background(fill)
                        .toggleable(value = selected, role = Role.RadioButton, onValueChange = { onChoose(mode) }),
                    contentAlignment = Alignment.Center,
                ) { Text(mode.title, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
            }
        }
        androidx.compose.animation.AnimatedContent(current, label = "speedDetail") { mode ->
            Text(mode.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        // The row handles the tap, so the switch only shows the state.
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Penpot 27 · 1b / 1c / 1d: a small grey "Privacy" caption over a glass card holding one switch, off by default. Turned
 * on, Android is asked to let FastShare see where photos and videos were taken; until it does, the text says so.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun PrivacySection(state: UiState, controller: TransferController, atLocation: Boolean = false) {
    val context = LocalContext.current
    // Opened from the "left out" note's Location settings link: this switch is scrolled into view.
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(atLocation) {
        if (atLocation) {
            delay(250) // after the sheet has slid in and been laid out
            bring.bringIntoView()
        }
    }
    var allowed by remember { mutableStateOf(TransferController.mediaLocationAllowed(context)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = TransferController.mediaLocationAllowed(context)
        onPauseOrDispose { }
    }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
        allowed = TransferController.mediaLocationAllowed(context)
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(bring), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Privacy", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(horizontal = 16.dp, vertical = 8.dp)) {
            SwitchRow("Send location with photos and videos", com.fastshare.android.model.LocationSetting.subtitle(state.sendLocation, allowed),
                state.sendLocation) { on ->
                controller.setSendLocation(on)
                if (on && !allowed && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    ask.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
                }
            }
            // After "Don't ask again" Android won't ask any more: the app's settings are the way left to allow it.
            if (com.fastshare.android.model.LocationSetting.showSettingsLink(state.sendLocation, allowed)) {
                TextButton(onClick = {
                    context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Open settings") }
            }
        }
    }
}

@Composable
internal fun successTone() = Color(0xFF7DF0B5)

/** Your own picture behind the glass, or FastShare's dusk scene. */
@Composable
private fun WallpaperSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val version by Wallpaper.version.collectAsState()
    val custom = remember(version) { Wallpaper.isSet(context) }
    var failed by remember { mutableStateOf(false) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) scope.launch { failed = !Wallpaper.set(context, uri) } }
    Section("Wallpaper", if (failed) "That picture couldn't be opened. Try another." else if (custom) "Your picture is behind the glass." else "The dusk scene is behind the glass. Choose any photo instead.") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text(if (custom) "Change photo" else "Choose photo") }
            if (custom) TextButton(onClick = { Wallpaper.clear(context); failed = false }) { Text("Use dusk scene") }
        }
    }
}

/**
 * Double Snap: an optional way to send and accept with two finger snaps. Off by default; nothing here asks for
 * the camera or microphone until the user opens a snap screen.
 */
@Composable
private fun DoubleSnapSection() {
    val context = LocalContext.current
    val snap by com.fastshare.android.snap.SnapSettings.prefs.collectAsState()
    LaunchedEffect(Unit) { com.fastshare.android.snap.SnapSettings.load(context) }
    fun change(f: (com.fastshare.android.snap.SnapPrefs) -> com.fastshare.android.snap.SnapPrefs) = com.fastshare.android.snap.SnapSettings.update(context, f)
    var ownerNote by remember { mutableStateOf<String?>(null) }
    Section("Gestures", "Snap your fingers twice to send, or to catch files someone sends you.") {
        SwitchRow("Double Snap", "Off by default. The camera and microphone are used only while a snap screen is open, and nothing is recorded.",
            snap.enabled) { on -> change { it.copy(enabled = on) } }
        if (snap.enabled) {
            SwitchRow("Snap to Send", "Double-snap to send files to your selected device.", snap.snapToSend) { on -> change { it.copy(snapToSend = on) } }
            SwitchRow("Snap to Catch", "Double-snap to accept incoming files. Accept and Decline stay available.", snap.snapToCatch) { on -> change { it.copy(snapToCatch = on) } }
            SwitchRow("Owner check", ownerNote ?: "After the snap, confirm it's you with this phone's fingerprint, face unlock or PIN. FastShare stores no face data.",
                snap.ownerCheck) { on ->
                if (!on) { change { it.copy(ownerCheck = false) }; ownerNote = null; return@SwitchRow }
                // Turned on only after a successful test with the phone's own lock.
                val activity = context as? androidx.fragment.app.FragmentActivity
                val strength = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK or androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
                if (activity == null || androidx.biometric.BiometricManager.from(context).canAuthenticate(strength) != androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS) {
                    ownerNote = "Set up a screen lock (fingerprint, face or PIN) on this phone first."
                    return@SwitchRow
                }
                androidx.biometric.BiometricPrompt(activity, androidx.core.content.ContextCompat.getMainExecutor(context),
                    object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                            change { it.copy(ownerCheck = true) }; ownerNote = null
                        }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { ownerNote = "Not turned on: $errString" }
                    }).authenticate(androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Confirm it's you").setSubtitle("To use your phone's lock after each double snap").setAllowedAuthenticators(strength).build())
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Gesture sensitivity", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color(0x1FFFFFFF)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    com.fastshare.android.snap.SnapSensitivity.entries.forEach { level ->
                        val selected = level == snap.sensitivity
                        Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(18.dp)).background(if (selected) Color.White else Color.Transparent)
                            .toggleable(value = selected, role = Role.RadioButton, onValueChange = { change { it.copy(sensitivity = level) } }),
                            contentAlignment = Alignment.Center) {
                            Text(level.name, color = if (selected) Color(0xFF101318) else Color(0xD9FFFFFF), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        }
                    }
                }
                Text(when (snap.sensitivity) {
                    com.fastshare.android.snap.SnapSensitivity.Low -> "Needs a clear, loud snap close to the phone. Fewest accidental triggers."
                    com.fastshare.android.snap.SnapSensitivity.Medium -> "A normal snap at arm's length."
                    com.fastshare.android.snap.SnapSensitivity.High -> "Also takes softer or slower snaps. Use in quiet rooms."
                }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            SwitchRow("Sound effects", "A soft tick for each snap it hears.", snap.sounds) { on -> change { it.copy(sounds = on) } }
            SwitchRow("Visual effects", "\"Snap.\" pops as each snap is recognised.", snap.visuals) { on -> change { it.copy(visuals = on) } }
        }
    }
}


/** The name and photo other devices see for this phone. The photo only goes to devices this phone is paired with. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ThisPhoneSection(state: UiState, controller: TransferController) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val photoVersion by com.fastshare.android.DeviceProfile.version.collectAsState()
    val photo = remember(photoVersion) { com.fastshare.android.DeviceProfile.ownBitmap(context)?.asImageBitmap() }
    var name by remember(state.deviceName) { mutableStateOf(state.deviceName.ifBlank { com.fastshare.android.DeviceName.value }) }
    var photoFailed by remember { mutableStateOf(false) }
    var cropping by remember { mutableStateOf<Uri?>(null) }
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        // The picture opens in the circle editor first, so the person sees how it will look and can line it up.
        if (uri != null) { photoFailed = false; cropping = uri }
    }
    cropping?.let { chosen ->
        PhotoCropDialog(
            chosen,
            onUse = { square ->
                cropping = null
                scope.launch { photoFailed = !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { controller.setProfilePhotoBitmap(square) } }
            },
            onCancel = { cropping = null },
        )
    }
    val custom = remember(state.deviceName) { com.fastshare.android.DeviceName.custom(context) != null }
    Section("This phone", "How you appear on other devices.") {
        // The photo button goes under the picture rather than squeeze to one letter a line in a very narrow window.
        val stacked = LocalScreenLayout.current.stackButtons
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = if (stacked) 1 else Int.MAX_VALUE) {
            Box(
                Modifier.size(72.dp).clip(androidx.compose.foundation.shape.CircleShape).background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (photo != null) androidx.compose.foundation.Image(photo, "Your photo", Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                else Text(name.trim().take(1).uppercase().ifEmpty { "?" }, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = colors.onPrimaryContainer)
            }
            Column(Modifier.align(Alignment.CenterVertically), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(onClick = {
                    photoFailed = false
                    pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (photo != null) "Change photo" else "Choose photo", textAlign = TextAlign.Center) }
                if (photo != null) TextButton(onClick = { photoFailed = false; controller.clearProfilePhoto() }) { Text("Remove photo") }
            }
        }
        if (photoFailed) Text("That picture couldn't be used. Try another.", color = colors.error, fontSize = 13.sp)
        // Who may see the photo: only paired devices (the default), or everyone on the same Wi-Fi.
        SwitchRow(
            "Show my photo to everyone nearby",
            if (state.photoPublic) "On. Anyone on this Wi-Fi can see your photo." else "Off. Only devices you've paired can see your photo.",
            state.photoPublic, controller::setPhotoPublic,
        )
        androidx.compose.material3.OutlinedTextField(
            value = name, onValueChange = { name = it.take(40) },
            label = { Text("Device name") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { controller.setDeviceName(name) }, enabled = name.isNotBlank() && name.trim() != state.deviceName) { Text("Save name") }
            if (custom) TextButton(onClick = { controller.setDeviceName("") }) { Text("Use the phone's own name") }
        }
    }
}

/** Penpot 32 · B: the three taps that let Android give an app from outside a store Usage access. */
@Composable
private fun UsageAccessSteps(onOpenAppInfo: () -> Unit, onOpenUsageAccess: () -> Unit, onNotNow: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Color(0x1AFFFFFF)).border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(24.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Full effect on the home screen", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text("Android blocks this for apps from outside a store. Three taps, once.", color = muted, fontSize = 13.sp)
        }
        @Composable
        fun Step(number: Int, title: String, detail: String, onDetail: (() -> Unit)? = null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(Color(0xFFB79BFF)), contentAlignment = Alignment.Center) {
                    Text("$number", color = Color(0xFF14101F), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    if (onDetail == null) Text(detail, color = muted, fontSize = 13.sp)
                    else Text(detail, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onDetail))
                }
            }
        }
        Step(1, "Open App info", "Tap the button below")
        Step(2, "Tap the three dots", "Choose Allow restricted settings")
        Step(3, "Come back", "Then turn on Usage access", onOpenUsageAccess)
        FsPillButton("Open App info", onOpenAppInfo, Modifier.fillMaxWidth())
        TextButton(onClick = onNotNow, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Not now", color = muted) }
    }
}
