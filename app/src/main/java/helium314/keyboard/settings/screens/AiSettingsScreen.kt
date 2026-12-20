// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.tools.AiService
import helium314.keyboard.latin.tools.AiSettings
import helium314.keyboard.latin.tools.ScreenshotClipboardObserver
import helium314.keyboard.settings.SearchSettingsScreen
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiSettingsScreen(
    onClickBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var provider by remember { mutableStateOf(AiSettings.getProvider(context)) }
    var apiKey by remember { mutableStateOf(AiSettings.getApiKey(context)) }
    var baseUrl by remember { mutableStateOf(AiSettings.getBaseUrl(context)) }
    var model by remember { mutableStateOf(AiSettings.getModel(context)) }
    var passManager by remember { mutableStateOf(AiSettings.getDefaultPassManager(context)) }
    var autoScreenshots by remember { mutableStateOf(AiSettings.isAutoScreenshotClipboardEnabled(context)) }
    var hasMediaPerm by remember { mutableStateOf(ScreenshotClipboardObserver.hasMediaReadPermission(context)) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMediaPerm = granted || ScreenshotClipboardObserver.hasMediaReadPermission(context)
    }
    var showKey by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }

    SearchSettingsScreen(
        onClickBack = onClickBack,
        title = stringResource(R.string.settings_screen_ai_tools),
        settings = emptyList(),
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)) { innerPadding ->
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "KI-Anbieter (für ✨ KI-Assistent & Übersetzer)",
                    style = MaterialTheme.typography.titleMedium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = provider == AiSettings.PROVIDER_GEMINI,
                        onClick = {
                            provider = AiSettings.PROVIDER_GEMINI
                            AiSettings.setProvider(context, provider)
                            if (model.startsWith("gpt") || model.startsWith("llama") || model.isBlank()) {
                                model = AiSettings.DEFAULT_GEMINI_MODEL
                                AiSettings.setModel(context, model)
                            }
                            testStatus = null
                        },
                        label = { Text("Google Gemini") }
                    )
                    FilterChip(
                        selected = provider == AiSettings.PROVIDER_OPENAI,
                        onClick = {
                            provider = AiSettings.PROVIDER_OPENAI
                            AiSettings.setProvider(context, provider)
                            if (model.startsWith("gemini") || model.isBlank()) {
                                model = AiSettings.DEFAULT_OPENAI_MODEL
                                AiSettings.setModel(context, model)
                            }
                            testStatus = null
                        },
                        label = { Text("OpenAI-kompatibel") }
                    )
                }

                if (provider == AiSettings.PROVIDER_OPENAI) {
                    Text(
                        text = "Schnellauswahl",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = baseUrl == "https://api.openai.com/v1",
                            onClick = {
                                baseUrl = "https://api.openai.com/v1"
                                model = "gpt-4o-mini"
                                AiSettings.setBaseUrl(context, baseUrl)
                                AiSettings.setModel(context, model)
                            },
                            label = { Text("OpenAI") }
                        )
                        FilterChip(
                            selected = baseUrl == "https://openrouter.ai/api/v1",
                            onClick = {
                                baseUrl = "https://openrouter.ai/api/v1"
                                model = "google/gemini-2.5-flash"
                                AiSettings.setBaseUrl(context, baseUrl)
                                AiSettings.setModel(context, model)
                            },
                            label = { Text("OpenRouter") }
                        )
                        FilterChip(
                            selected = baseUrl == "https://api.groq.com/openai/v1",
                            onClick = {
                                baseUrl = "https://api.groq.com/openai/v1"
                                model = "llama-3.3-70b-versatile"
                                AiSettings.setBaseUrl(context, baseUrl)
                                AiSettings.setModel(context, model)
                            },
                            label = { Text("Groq") }
                        )
                    }
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = {
                            baseUrl = it
                            AiSettings.setBaseUrl(context, it)
                        },
                        label = { Text("Basis-URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        AiSettings.setApiKey(context, it)
                        testStatus = null
                    },
                    label = {
                        Text(
                            if (provider == AiSettings.PROVIDER_GEMINI) "Gemini API-Key (z. B. aus aistudio.google.com)"
                            else "API-Key"
                        )
                    },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showKey = !showKey }) {
                            Text(if (showKey) "Verbergen" else "Zeigen")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = model,
                    onValueChange = {
                        model = it
                        AiSettings.setModel(context, it)
                    },
                    label = { Text("Modell") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (provider == AiSettings.PROVIDER_GEMINI) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-flash-lite").forEach { preset ->
                            FilterChip(
                                selected = model == preset,
                                onClick = {
                                    model = preset
                                    AiSettings.setModel(context, preset)
                                },
                                label = { Text(preset) }
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        enabled = !testing,
                        onClick = {
                            testing = true
                            testStatus = null
                            scope.launch {
                                val res = AiService.testConnection(context)
                                testing = false
                                testStatus = res.fold(
                                    onSuccess = { "Verbindung erfolgreich!" },
                                    onFailure = { it.message ?: "Verbindung fehlgeschlagen." }
                                )
                            }
                        }
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("Verbindung testen")
                        }
                    }
                    testStatus?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (msg.startsWith("Verbindung erfolgreich"))
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.error
                        )
                    }
                }

                Text(
                    text = "Hinweis: Ohne API-Key nutzt der Übersetzer automatisch einen kostenlosen Basis-Modus. Für den ✨ KI-Assistenten und beste Übersetzungen einfach deinen Gemini- oder OpenAI-Key eintragen.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Text(
                    text = "Pass-Button (Passwortmanager)",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Wähle, ob der Pass-Button den Pass-Hub (Bitwarden, Samsung Pass, Google & mehr) öffnet oder direkt deinen bevorzugten Manager startet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AiSettings.PASS_MODE_HUB to "Alle im Hub (Empfohlen)",
                        AiSettings.PASS_MODE_BITWARDEN to "Direkt: Bitwarden",
                        AiSettings.PASS_MODE_SAMSUNG_PASS to "Direkt: Samsung Pass",
                        AiSettings.PASS_MODE_GOOGLE to "Direkt: Google Passwörter",
                    ).forEach { (id, label) ->
                        FilterChip(
                            selected = passManager == id,
                            onClick = {
                                passManager = id
                                AiSettings.setDefaultPassManager(context, id)
                            },
                            label = { Text(label) }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Screenshots → Zwischenablage",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = if (hasMediaPerm)
                                "Aktiv: Neue Screenshots landen automatisch im Clipboard und können direkt eingefügt werden."
                            else
                                "Erlaube einmalig den Foto-Zugriff, damit neue Screenshots automatisch im Clipboard landen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoScreenshots,
                        onCheckedChange = { enabled ->
                            autoScreenshots = enabled
                            AiSettings.setAutoScreenshotClipboardEnabled(context, enabled)
                            if (enabled && !hasMediaPerm) {
                                permLauncher.launch(ScreenshotClipboardObserver.requiredPermission())
                            }
                        }
                    )
                }
                if (autoScreenshots && !hasMediaPerm) {
                    Button(
                        onClick = {
                            permLauncher.launch(ScreenshotClipboardObserver.requiredPermission())
                        }
                    ) {
                        Text("Zugriff auf Screenshots erlauben")
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}
