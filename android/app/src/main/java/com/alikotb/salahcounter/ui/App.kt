package com.alikotb.salahcounter.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alikotb.salahcounter.CalibrationController
import com.alikotb.salahcounter.R
import com.alikotb.salahcounter.SessionHub
import com.alikotb.salahcounter.data.*
import com.alikotb.salahcounter.engine.EngineSnapshot
import com.alikotb.salahcounter.engine.LivePosture
import com.alikotb.salahcounter.engine.PocketProfile
import java.io.File

interface AppActions {
    fun startPrayer(prayer: PrayerType, rakahs: Int)
    fun stopPrayer()
    fun keepScreenOn(on: Boolean)
    fun share(file: File, mime: String)
    fun openBatterySettings()
}

// ---------- theme ----------
private val Green = Color(0xFF0B3D2E); private val Green2 = Color(0xFF145A41); private val Gold = Color(0xFFC9A227)
private val GoldDark = Color(0xFFD4AF37)

@Composable
private fun SalahTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF2E8B67), secondary = GoldDark, background = Color(0xFF0A1712), surface = Color(0xFF12241C),
        onBackground = Color(0xFFEDEFEA), onSurface = Color(0xFFEDEFEA), surfaceVariant = Color(0xFF1A3328))
    else lightColorScheme(primary = Green, secondary = Gold, background = Color(0xFFFAF7EF), surface = Color.White,
        onBackground = Color(0xFF10231B), onSurface = Color(0xFF10231B), surfaceVariant = Color(0xFFEFEBDD))
    MaterialTheme(colorScheme = scheme, content = content)
}

// ---------- string helpers for dynamic keys ----------
@Composable fun profileTitle(p: PocketProfile) = stringResource(when (p) {
    PocketProfile.RIGHT_THIGH -> R.string.profile_rightThigh; PocketProfile.LEFT_THIGH -> R.string.profile_leftThigh
    PocketProfile.SHIRT -> R.string.profile_shirt; PocketProfile.LOOSE -> R.string.profile_loose })
@Composable fun profileNote(p: PocketProfile) = stringResource(when (p) {
    PocketProfile.RIGHT_THIGH -> R.string.profile_rightThigh_note; PocketProfile.LEFT_THIGH -> R.string.profile_leftThigh_note
    PocketProfile.SHIRT -> R.string.profile_shirt_note; PocketProfile.LOOSE -> R.string.profile_loose_note })
@Composable fun postureTitle(p: LivePosture) = stringResource(when (p) {
    LivePosture.CALIBRATING -> R.string.posture_calibrating; LivePosture.TRANSITION -> R.string.posture_transition
    LivePosture.QIYAM -> R.string.posture_qiyam; LivePosture.RUKU -> R.string.posture_ruku; LivePosture.SUJOOD -> R.string.posture_sujood
    LivePosture.JALSAH -> R.string.posture_jalsah; LivePosture.TASHAHHUD -> R.string.posture_tashahhud })
@Composable fun warningText(code: String) = stringResource(when (code) {
    "calibrationMismatch" -> R.string.warn_calibrationMismatch; "longSujood" -> R.string.warn_longSujood
    "noJalsah" -> R.string.warn_noJalsah; "overTarget" -> R.string.warn_overTarget; "noAnchor" -> R.string.warn_noAnchor
    "unpairedSujood" -> R.string.warn_unpairedSujood; "interrupted" -> R.string.warn_interrupted; else -> R.string.warn_targetMismatch })

// ---------- root ----------
@Composable
fun AppRoot(settings: Settings, historyStore: HistoryStore, calibrations: CalibrationStore, calibration: CalibrationController, actions: AppActions) {
    SalahTheme {
        val running by SessionHub.running.collectAsStateWithLifecycle()
        val draft by SessionHub.draft.collectAsStateWithLifecycle()
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var history by remember { mutableStateOf(historyStore.load()) }
        var profile by remember { mutableStateOf(settings.profile) }
        var calVersion by remember { mutableIntStateOf(0) }
        val calibrated = remember(profile, calVersion, tab) { calibrations.get(profile) != null }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                NavigationBar {
                    val items = listOf(R.string.tab_pray to Icons.Filled.Home, R.string.calibrate to Icons.Filled.Refresh,
                        R.string.history to Icons.Filled.DateRange, R.string.settings to Icons.Filled.Settings)
                    items.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(stringResource(label), maxLines = 1) })
                    }
                }
            }
        ) { pad ->
            Box(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> PrayScreen(profile, calibrated, actions)
                    1 -> CalibrationScreen(profile, { profile = it; settings.profile = it }, calibration, calibrations, actions) { calVersion++ }
                    2 -> HistoryScreen(history, historyStore, actions) { history = it; historyStore.save(it) }
                    else -> SettingsScreen(settings, profile, { profile = it; settings.profile = it }, actions)
                }
            }
        }
        if (running) LiveScreen(actions)
        draft?.let { d ->
            if (!running) ResultDialog(d, onSave = { r -> history = listOf(r) + history; historyStore.save(history); SessionHub.draft.value = null },
                onDiscard = { SessionHub.draft.value = null })
        }
    }
}

@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface).padding(16.dp), content = content)
}

// ---------- pray ----------
@Composable
private fun PrayScreen(profile: PocketProfile, calibrated: Boolean, actions: AppActions) {
    var selected by rememberSaveable { mutableStateOf(PrayerType.FAJR) }
    var rakahs by rememberSaveable { mutableIntStateOf(2) }
    val error by SessionHub.serviceError.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.app_title), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        LazyVerticalGrid(GridCells.Fixed(3), Modifier.heightIn(max = 400.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), userScrollEnabled = false) {
            items(PrayerType.entries) { p ->
                val sel = p == selected
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(if (sel) Green else MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(1.5.dp, if (sel) Gold else Color.Transparent), RoundedCornerShape(14.dp))
                        .clickable { selected = p; rakahs = p.defaultRakahs }.padding(vertical = 12.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(p.arabic, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface)
                    Text(p.english, fontSize = 12.sp, color = if (sel) Color.White.copy(alpha = .8f) else Color.Gray)
                    Text("${p.defaultRakahs}", fontSize = 11.sp, color = if (sel) Gold else Color.Gray)
                }
            }
        }
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.rakah_count), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = { if (rakahs > 1) rakahs-- }, enabled = !selected.isFard) { Icon(Icons.Filled.KeyboardArrowDown, null) }
                Text("$rakahs", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = { if (rakahs < 12) rakahs++ }, enabled = !selected.isFard) { Icon(Icons.Filled.KeyboardArrowUp, null) }
            }
        }
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (calibrated) Icons.Filled.CheckCircle else Icons.Filled.Warning, null, tint = if (calibrated) Green2 else Color(0xFFE08A00))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(profileTitle(profile), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(if (calibrated) R.string.calibrated_yes else R.string.calibrated_no), fontSize = 12.sp, color = Color.Gray)
                }
            }
        }
        Button(onClick = { SessionHub.serviceError.value = null; actions.startPrayer(selected, rakahs) }, Modifier.fillMaxWidth().height(58.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Green), shape = RoundedCornerShape(14.dp)) {
            Text(stringResource(R.string.start_prayer), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        error?.let { Text("⚠ $it", color = Color(0xFFC62828), fontSize = 13.sp) }
        Text(stringResource(R.string.start_hint), fontSize = 13.sp, color = Color.Gray, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

// ---------- live ----------
@Composable
private fun LiveScreen(actions: AppActions) {
    val snap by SessionHub.snapshot.collectAsStateWithLifecycle()
    val prayer by SessionHub.prayer.collectAsStateWithLifecycle()
    val s = snap ?: return
    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Column(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Green, Color.Black))).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.current_prayer), color = Color.White.copy(alpha = .6f), fontSize = 13.sp)
            Text(prayer.bilingual, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(progress = { if (s.target > 0) (s.rakah.toFloat() / s.target).coerceAtMost(1f) else 0f },
                    modifier = Modifier.fillMaxSize(), color = Gold, trackColor = Color.White.copy(alpha = .08f), strokeWidth = 14.dp, strokeCap = StrokeCap.Round)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.rakah), color = Color.White.copy(alpha = .7f), fontSize = 16.sp)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text("${s.rakah} / ${s.target}", color = Color.White, fontSize = 64.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat(stringResource(R.string.sujood), "${s.sujood} / ${s.expectedSujood}", Modifier.weight(1f))
                Stat(stringResource(R.string.posture), postureTitle(s.posture), Modifier.weight(1f))
            }
            ConfidenceBar(s)
            if (s.complete) Text("✓ " + stringResource(R.string.prayer_complete), color = Gold, fontWeight = FontWeight.SemiBold)
            Text(stringResource(if (s.anchored) R.string.pocket_hint else R.string.anchor_hint), color = Color.White.copy(alpha = .6f), fontSize = 13.sp, textAlign = TextAlign.Center)
            Text(stringResource(R.string.limits_android), color = Color.White.copy(alpha = .45f), fontSize = 11.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Button(onClick = { actions.stopPrayer() }, Modifier.fillMaxWidth().height(54.dp), colors = ButtonDefaults.buttonColors(containerColor = Gold, contentColor = Color.Black),
                shape = RoundedCornerShape(14.dp)) { Text(stringResource(R.string.stop), fontWeight = FontWeight.Bold, fontSize = 17.sp) }
        }
    }
}

@Composable
private fun Stat(title: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = .07f)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = Color.White.copy(alpha = .6f), fontSize = 12.sp)
        Text(value, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ConfidenceBar(s: EngineSnapshot) {
    val c = if (s.anchored && s.posture != LivePosture.TRANSITION) s.confidence.toFloat() else 0f
    Column(Modifier.fillMaxWidth()) {
        Row { Text(stringResource(R.string.confidence), color = Color.White.copy(alpha = .7f), fontSize = 12.sp, modifier = Modifier.weight(1f)); Text(Fmt.percent(c.toDouble()), color = Color.White.copy(alpha = .7f), fontSize = 12.sp) }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(progress = { c }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            color = if (c >= .75f) Gold else if (c >= .5f) Color(0xFFFFA000) else Color(0xFFE53935), trackColor = Color.White.copy(alpha = .1f))
    }
}

// ---------- result ----------
@Composable
private fun ResultDialog(d: PrayerRecord, onSave: (PrayerRecord) -> Unit, onDiscard: () -> Unit) {
    var rakahs by remember(d.id) { mutableIntStateOf(d.detectedRakahs) }
    var sujood by remember(d.id) { mutableIntStateOf(d.detectedSujood) }
    var notes by remember(d.id) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.prayer_summary)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                KV(stringResource(R.string.prayer), d.prayer.bilingual)
                KV(stringResource(R.string.detected_rakahs), "${d.detectedRakahs} / ${d.targetRakahs}")
                KV(stringResource(R.string.detected_sujood), "${d.detectedSujood} / ${d.targetRakahs * 2}")
                if (d.sahw > 0) KV(stringResource(R.string.sahw_detected), "${d.sahw}")
                if (d.tilawah > 0) KV(stringResource(R.string.tilawah_detected), "${d.tilawah}")
                KV(stringResource(R.string.reliability), Fmt.percent(d.reliability))
                KV(stringResource(R.string.duration), Fmt.duration(d.durationSec))
                if (d.warnings.isNotEmpty()) {
                    HorizontalDivider()
                    d.warnings.forEach { Text("⚠ " + warningText(it), fontSize = 12.sp) }
                }
                HorizontalDivider()
                Text(stringResource(R.string.correction), fontWeight = FontWeight.SemiBold)
                StepRow(stringResource(R.string.rakah), rakahs, { rakahs = it }, 0..20)
                StepRow(stringResource(R.string.sujood), sujood, { sujood = it }, 0..40)
                OutlinedTextField(notes, { notes = it }, label = { Text(stringResource(R.string.notes)) }, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.not_validity), fontSize = 11.sp, color = Color.Gray)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(d.copy(correctedRakahs = if (rakahs != d.detectedRakahs) rakahs else null,
                    correctedSujood = if (sujood != d.detectedSujood) sujood else null, notes = notes))
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.discard)) } }
    )
}

@Composable private fun KV(k: String, v: String) = Row { Text(k, color = Color.Gray, modifier = Modifier.weight(1f)); Text(v, fontWeight = FontWeight.SemiBold) }

@Composable
private fun StepRow(label: String, value: Int, onChange: (Int) -> Unit, range: IntRange) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        IconButton(onClick = { if (value > range.first) onChange(value - 1) }) { Icon(Icons.Filled.KeyboardArrowDown, null) }
        Text("$value", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        IconButton(onClick = { if (value < range.last) onChange(value + 1) }) { Icon(Icons.Filled.KeyboardArrowUp, null) }
    }
}

// ---------- calibration ----------
@Composable
private fun CalibrationScreen(profile: PocketProfile, setProfile: (PocketProfile) -> Unit, ctl: CalibrationController,
                              store: CalibrationStore, actions: AppActions, onSaved: () -> Unit) {
    val st by ctl.state.collectAsStateWithLifecycle()
    val active = st.phase == CalibrationController.Phase.PREPARE || st.phase == CalibrationController.Phase.HOLD
    DisposableEffect(active) { actions.keepScreenOn(active); onDispose { actions.keepScreenOn(false) } }
    var stored by remember(profile, st.phase) { mutableStateOf(store.get(profile)) }
    val stepTitles = listOf(R.string.cal_step_stand, R.string.cal_step_ruku, R.string.cal_step_sujood, R.string.cal_step_sit)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.calibrate), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        ProfilePicker(profile, setProfile, enabled = !active)
        Text(profileNote(profile), fontSize = 13.sp, color = Color.Gray)
        Card {
            when (st.phase) {
                CalibrationController.Phase.IDLE -> {
                    Text(stringResource(R.string.cal_intro), fontSize = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { ctl.begin(profile) }, Modifier.fillMaxWidth().height(50.dp), colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                        Text(stringResource(R.string.cal_start), fontWeight = FontWeight.Bold)
                    }
                }
                CalibrationController.Phase.PREPARE, CalibrationController.Phase.HOLD -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${st.step + 1} / ${CalibrationController.STEPS.size}", color = Color.Gray, fontSize = 12.sp)
                    Text(stringResource(stepTitles[st.step]), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(if (st.phase == CalibrationController.Phase.HOLD) R.string.cal_hold else R.string.cal_prepare),
                        color = if (st.phase == CalibrationController.Phase.HOLD) Green2 else Color.Gray)
                    Text("${st.secondsLeft}", fontSize = 60.sp, fontWeight = FontWeight.ExtraBold)
                    TextButton(onClick = { ctl.cancel() }) { Text(stringResource(R.string.cancel)) }
                }
                CalibrationController.Phase.DONE -> {
                    val q = st.quality!!
                    Text(stringResource(when (q.rating) { "good" -> R.string.cal_quality_good; "fair" -> R.string.cal_quality_fair; else -> R.string.cal_quality_poor }),
                        fontWeight = FontWeight.SemiBold, color = if (q.rating == "poor") Color(0xFFE08A00) else Green2)
                    Text("${stringResource(R.string.sep_stand_sujood)}: ${q.standSujood.toInt()}°", fontSize = 13.sp, color = Color.Gray)
                    q.sujoodSit?.let { Text("${stringResource(R.string.sep_sujood_sit)}: ${it.toInt()}°", fontSize = 13.sp, color = Color.Gray) }
                    Text(stringResource(if (q.rukuDetectable) R.string.ruku_detectable else R.string.ruku_not_detectable), fontSize = 13.sp, color = Color.Gray)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = { ctl.begin(profile) }, Modifier.weight(1f)) { Text(stringResource(R.string.retry)) }
                        Button(onClick = { st.pending?.let { store.set(it) }; ctl.cancel(); onSaved() }, Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Green)) { Text(stringResource(R.string.save)) }
                    }
                }
                CalibrationController.Phase.FAILED -> {
                    Text(stringResource(R.string.cal_fail_moving), color = Color(0xFFE08A00))
                    Button(onClick = { ctl.begin(profile) }, colors = ButtonDefaults.buttonColors(containerColor = Green)) { Text(stringResource(R.string.retry)) }
                }
            }
        }
        stored?.let { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stringResource(R.string.last_calibration)}: ${Fmt.dateTime(c.createdAt)}", fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { store.clear(profile); stored = null; onSaved() }) { Text(stringResource(R.string.delete), color = Color(0xFFC62828)) }
            }
        }
    }
}

@Composable
private fun ProfilePicker(profile: PocketProfile, set: (PocketProfile) -> Unit, enabled: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.pocket_position), fontWeight = FontWeight.SemiBold)
        PocketProfile.entries.forEach { p ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
                .clickable(enabled = enabled) { set(p) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = p == profile, onClick = { set(p) }, enabled = enabled)
                Text(profileTitle(p))
            }
        }
    }
}

// ---------- history ----------
@Composable
private fun HistoryScreen(records: List<PrayerRecord>, store: HistoryStore, actions: AppActions, update: (List<PrayerRecord>) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.history), fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (records.isNotEmpty()) TextButton(onClick = { actions.share(store.exportCsv(records), "text/csv") }) { Text(stringResource(R.string.export_csv)) }
        }
        if (records.isEmpty()) Text(stringResource(R.string.history_empty), color = Color.Gray)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(records, key = { it.id }) { r ->
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.prayer.bilingual, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("${r.finalRakahs}/${r.targetRakahs}", fontWeight = FontWeight.Bold, color = if (r.finalRakahs == r.targetRakahs) Green2 else Color(0xFFE08A00))
                    }
                    Text("${Fmt.dateTime(r.date)}   ${stringResource(R.string.sujood)} ${r.finalSujood}   ${Fmt.percent(r.reliability)}${if (r.wasCorrected) "  ✎" else ""}",
                        fontSize = 12.sp, color = Color.Gray)
                    if (r.notes.isNotBlank()) Text(r.notes, fontSize = 12.sp)
                    Row {
                        r.traceFile?.let { f ->
                            TextButton(onClick = { actions.share(File(File(ctx.filesDir, "traces"), f), "text/csv") }) { Text(stringResource(R.string.share_trace), fontSize = 12.sp) }
                        }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = {
                            r.traceFile?.let { File(File(ctx.filesDir, "traces"), it).delete() }
                            update(records.filter { it.id != r.id })
                        }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = Color.Gray) }
                    }
                }
            }
        }
    }
}

// ---------- settings ----------
@Composable
private fun SettingsScreen(settings: Settings, profile: PocketProfile, setProfile: (PocketProfile) -> Unit, actions: AppActions) {
    var haptics by remember { mutableStateOf(settings.haptics) }
    var tol by remember { mutableFloatStateOf(settings.tolerance) }
    var traces by remember { mutableStateOf(settings.recordTraces) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.settings), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        ProfilePicker(profile, setProfile)
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.haptics), modifier = Modifier.weight(1f))
                Switch(haptics, { haptics = it; settings.haptics = it })
            }
            Text(stringResource(R.string.haptics_footer), fontSize = 12.sp, color = Color.Gray)
        }
        Card {
            Text("${stringResource(R.string.motion_tolerance)}: ${"%.1f".format(java.util.Locale.US, tol)}×")
            Slider(tol, { tol = (Math.round(it * 10) / 10f); settings.tolerance = tol }, valueRange = 0.6f..2.0f, steps = 13)
            Text(stringResource(R.string.motion_tolerance_footer), fontSize = 12.sp, color = Color.Gray)
        }
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.record_traces), modifier = Modifier.weight(1f))
                Switch(traces, { traces = it; settings.recordTraces = it })
            }
            Text(stringResource(R.string.traces_footer), fontSize = 12.sp, color = Color.Gray)
        }
        Card {
            Text(stringResource(R.string.about_limits), fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.limits_android), fontSize = 13.sp)
            TextButton(onClick = { actions.openBatterySettings() }) { Text(stringResource(R.string.battery_settings)) }
            Text(stringResource(R.string.not_validity), fontSize = 13.sp)
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.privacy_note), fontSize = 13.sp)
        }
    }
}
