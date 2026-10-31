package avn.app.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import avn.app.BuildConfig
import avn.app.core.consent.ConsentScope
import avn.app.core.permissions.Access
import avn.app.core.service.AssistantService
import avn.app.data.SettingEntity
import avn.app.data.SettingKeys
import avn.app.vision.OcrCapture
import avn.contracts.Event
import avn.contracts.OcrResult
import avn.engine.DecisionRecord
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

// WS03-02: the Debug tab drives the fakes (wake word, transcript, event injection); debug builds only.
private val TABS = listOf("Onboarding", "Read text", "See objects", "Settings", "Alert log") +
    if (BuildConfig.DEBUG) listOf("Debug") else emptyList()
private val MOCK_SCENARIOS = listOf("ok", "timeout", "error", "empty")
private val SETTING_FIELDS = listOf(
    SettingKeys.BACKEND_URL to "Backend URL",
    SettingKeys.API_KEY to "Install API key",
    SettingKeys.EMERGENCY_CONTACTS to "Emergency contacts (comma separated, team phones only)",
    SettingKeys.SPEECH_RATE to "Speech rate (1.0 = normal)"
)

@Composable
fun AvnScreens(deps: UiDeps) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        // Six tabs do not fit a portrait phone; scroll sideways instead of wrapping or clipping.
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TABS.forEachIndexed { index, name ->
                TextButton(onClick = { tab = index }, enabled = tab != index) { Text(name) }
            }
        }
        when (tab) {
            0 -> OnboardingScreen(deps)
            1 -> ReadTextScreen(deps)
            2 -> ObjectDetectionScreen(deps)
            3 -> SettingsScreen(deps)
            4 -> AlertLogScreen(deps)
            5 -> DebugScreen(deps)
        }
    }
}

/** One-shot snapshot inference with the bundled YOLOv8n ONNX model. */
@Composable
private fun ObjectDetectionScreen(deps: UiDeps) {
    val scope = rememberCoroutineScope()
    var detections by remember { mutableStateOf<List<avn.app.vision.Detection>>(emptyList()) }
    var status by remember { mutableStateOf("Point the camera at a scene, then check what the model sees.") }
    var processing by remember { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("See objects", style = MaterialTheme.typography.titleMedium)
        Text("Runs the on-device YOLO model on one camera capture. Frames are not saved.")
        Button(
            enabled = !processing,
            onClick = {
                scope.launch {
                    processing = true
                    detections = emptyList()
                    status = "Capturing and detecting…"
                    try {
                        when (val result = deps.detectObjects()) {
                            is UiDeps.ObjectCapture.Found -> {
                                detections = result.detections
                                val names = result.detections.map { it.label }.distinct()
                                status = "I see: ${names.joinToString()}."
                                deps.say(status)
                            }
                            UiDeps.ObjectCapture.Busy -> status = "A detection is already running."
                            UiDeps.ObjectCapture.CameraUnavailable -> {
                                status = "Camera unavailable. Grant camera permission and retry."
                                deps.say(status)
                            }
                            UiDeps.ObjectCapture.NothingFound -> {
                                status = "No supported object detected. Try better light or move closer."
                                deps.say(status)
                            }
                            UiDeps.ObjectCapture.Failed -> {
                                status = "Object detection failed. Try again."
                                deps.say(status)
                            }
                        }
                    } finally {
                        processing = false
                    }
                }
            }
        ) { Text(if (processing) "Detecting…" else "Check scene") }
        Text(status)
        detections.forEach { detection ->
            Text("${detection.label} · ${"%.0f".format(detection.confidence * 100)}%")
        }
    }
}

/** OCR follows the reference repo's capture-then-read flow; it never runs on every camera frame. */
@Composable
private fun ReadTextScreen(deps: UiDeps) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<OcrResult?>(null) }
    var status by remember { mutableStateOf("Capture a still image when text is in view.") }
    var processing by remember { mutableStateOf(false) }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Read text", style = MaterialTheme.typography.titleMedium)
        Text("OCR runs only when you ask. The captured frame and recognized text are kept in memory only.")
        Button(
            enabled = !processing,
            onClick = {
                scope.launch {
                    processing = true
                    result = null
                    status = "Capturing and reading…"
                    try {
                        when (val capture = deps.captureText()) {
                            is OcrCapture.Found -> {
                                result = capture.result
                                status = "Text captured. Press Read aloud when ready."
                                deps.say("Text captured. Press Read aloud to hear it.")
                            }
                            OcrCapture.Busy -> status = "A text reading is already in progress."
                            OcrCapture.CameraUnavailable -> {
                                status = "Camera is not connected yet."
                                deps.say("The camera is not available yet.")
                            }
                            OcrCapture.NoText -> {
                                status = "No readable text found. Try moving closer and holding still."
                                deps.say(status)
                            }
                            OcrCapture.Failed -> {
                                status = "Text reading failed. Please try again."
                                deps.say(status)
                            }
                        }
                    } finally {
                        processing = false
                    }
                }
            }
        ) { Text(if (processing) "Reading…" else "Capture text") }

        Text(status)
        result?.let { captured ->
            Text("Recognized text", style = MaterialTheme.typography.titleSmall)
            Text(captured.text)
            Text("Language: ${captured.language} · Confidence: ${"%.2f".format(captured.confidence)}")
            Row {
                Button(onClick = { deps.readText(captured.text) }) { Text("Read aloud") }
                TextButton(
                    onClick = {
                        result = null
                        status = "Captured text cleared from this screen."
                    }
                ) { Text("Clear") }
            }
        }
    }
}

@Composable
private fun OnboardingScreen(deps: UiDeps) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<Access?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val access = pending
        if (!granted && access != null) deps.say(access.deniedSpeech)
        if (granted && access == Access.CAMERA) {
            (context as? ComponentActivity)?.let(deps::bindCamera)
        }
        refresh++
    }
    // Special access is granted in system settings, so re-check every time the app comes back.
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        val missing = deps.permissions.missing()
        val summary = if (missing.isEmpty()) {
            "All permissions are granted."
        } else {
            "Setup has ${missing.size} steps left: " + missing.joinToString { it.label }
        }
        deps.say(summary)
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Permissions", style = MaterialTheme.typography.titleMedium)
        key(refresh) {
            Access.entries.forEach { access ->
                val granted = deps.permissions.isGranted(access)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${access.label}: ${if (granted) "granted" else "missing"}", Modifier.weight(1f))
                    Button(
                        enabled = !granted,
                        onClick = {
                            // WS17-01: accessibility needs spoken steps (and "restricted settings" when sideloaded).
                            val guidance = when (access) {
                                Access.ACCESSIBILITY -> deps.permissions.accessibilityGuidance()
                                else -> null
                            }
                            deps.say(guidance ?: access.label)
                            val permission = access.permission
                            if (permission != null) {
                                pending = access
                                launcher.launch(permission)
                            } else {
                                val opened = runCatching {
                                    context.startActivity(deps.permissions.settingsIntent(access))
                                }
                                if (opened.isFailure) deps.say("I could not open that settings page.")
                            }
                        }
                    ) { Text("Grant") }
                }
            }
        }

        Text("Consent", style = MaterialTheme.typography.titleMedium)
        ConsentScope.entries.forEach { scope ->
            var on by remember { mutableStateOf(deps.consent.isGranted(scope)) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(scope.label, Modifier.weight(1f))
                Switch(
                    checked = on,
                    onCheckedChange = {
                        on = it
                        if (it) deps.consent.grant(scope) else deps.consent.revoke(scope)
                        deps.say("${scope.label}: ${if (it) "allowed" else "not allowed"}")
                    }
                )
            }
        }

        Button(onClick = { AssistantService.start(context) }) { Text("Start assistant") }
        Button(onClick = { AssistantService.stop(context) }) { Text("Stop assistant") }
    }
}

@Composable
private fun SettingsScreen(deps: UiDeps) {
    val scope = rememberCoroutineScope()
    var values by remember { mutableStateOf(emptyMap<String, String>()) }
    var saved by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        values = SETTING_FIELDS.associate { (key, _) -> key to (deps.settings.get(key) ?: "") }
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SETTING_FIELDS.forEach { (key, label) ->
            OutlinedTextField(
                value = values[key] ?: "",
                onValueChange = {
                    values = values + (key to it)
                    saved = false
                },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Button(
            onClick = {
                scope.launch {
                    values.forEach { (key, value) -> deps.settings.put(SettingEntity(key, value.trim())) }
                    saved = true
                    deps.say("Settings saved.")
                }
            }
        ) { Text("Save") }
        if (saved) Text("Saved")
    }
}

@Composable
private fun AlertLogScreen(deps: UiDeps) {
    val decisions by deps.priorityEngine.decisions.collectAsState()
    val rows by deps.alertLog.observeRecent(500).collectAsState(initial = emptyList())
    Text("Engine decisions (this session, newest first)", style = MaterialTheme.typography.titleMedium)
    if (decisions.isEmpty() && rows.isEmpty()) {
        Text("No decisions yet. Inject an event from the Debug tab, or use Read text / See objects.")
    }
    LazyColumn {
        items(decisions.asReversed()) { record -> Text(alertLine(record)) }
        items(rows, key = { it.id }) { row ->
            Text("${row.level} ${row.type} ${row.label}: ${row.decision} ${row.reason ?: ""}")
        }
    }
}

@Composable
private fun DebugScreen(deps: UiDeps) {
    val scope = rememberCoroutineScope()
    val state by deps.store.state.collectAsState()
    val spoken by deps.speaker.spoken.collectAsState()
    val scenario by deps.settings.observe(SettingKeys.MOCK_SCENARIO).collectAsState(initial = null)
    var transcript by remember { mutableStateOf("") }
    var eventJson by remember { mutableStateOf("") }
    var eventError by remember { mutableStateOf(false) }
    var forcedOffline by remember { mutableStateOf(deps.connectivity.forcedOffline) }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (BuildConfig.DEBUG) {
            Button(onClick = { deps.wakeWord.trigger() }) { Text("Fake wake word") }

            OutlinedTextField(
                value = transcript,
                onValueChange = { transcript = it },
                label = { Text("Transcript text") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(enabled = transcript.isNotBlank(), onClick = { deps.stt.inject(transcript) }) {
                Text("Inject transcript")
            }
        }

        OutlinedTextField(
            value = eventJson,
            onValueChange = { eventJson = it },
            label = { Text("Event JSON (contract schema)") },
            isError = eventError,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val event = runCatching { Json.decodeFromString(Event.serializer(), eventJson) }.getOrNull()
                eventError = event == null
                if (event != null) deps.engine.submit(event)
            }
        ) { Text("Inject event") }
        if (eventError) Text("Not a valid Event. Unknown fields and enum values are rejected.")

        Button(
            onClick = {
                forcedOffline = !forcedOffline
                deps.connectivity.forceOffline(forcedOffline)
            }
        ) { Text(if (forcedOffline) "Stop forcing offline" else "Force offline") }

        Text("X-Mock-Scenario: ${scenario ?: "ok"}")
        Row {
            MOCK_SCENARIOS.forEach { name ->
                TextButton(
                    onClick = { scope.launch { deps.settings.put(SettingEntity(SettingKeys.MOCK_SCENARIO, name)) } }
                ) { Text(name) }
            }
        }

        Text("App state", style = MaterialTheme.typography.titleMedium)
        Text(state.copy(moduleHealth = emptyMap()).toString())
        state.moduleHealth.forEach { (module, health) -> Text("$module: $health") }

        Text("Fake speaker (last ${spoken.size})", style = MaterialTheme.typography.titleMedium)
        spoken.forEach { Text("${it.level}: ${it.text}") }
    }
}

/** One Alert log line: level, what, where, then what the engine did and why. Never content text. */
internal fun alertLine(r: DecisionRecord): String {
    val what = listOfNotNull(r.label ?: r.type.name.lowercase(), r.side?.name?.lowercase(), r.band?.name?.lowercase())
    val why = r.reason?.name?.lowercase() ?: r.note
    val level = r.level?.name ?: "-"
    val risk = r.risk?.let { " risk $it" } ?: ""
    return "$level ${what.joinToString(" ")}$risk: ${r.decision.name.lowercase()}${why?.let { " ($it)" } ?: ""}"
}
