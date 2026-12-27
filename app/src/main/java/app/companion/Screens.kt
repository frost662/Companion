package app.companion

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

private const val SCREEN_CHAT = "chat"
private const val SCREEN_SETTINGS = "settings"

@Composable
fun CompanionApp(chat: ChatViewModel) {
    var screen by rememberSaveable { mutableStateOf(SCREEN_CHAT) }
    val pickModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) chat.pickModel(uri)
    }
    if (screen == SCREEN_SETTINGS) {
        SettingsScreen(chat, onBack = { screen = SCREEN_CHAT })
    } else {
        ChatScreen(
            chat = chat,
            onOpenSettings = { screen = SCREEN_SETTINGS },
            onPickModel = { pickModel.launch(arrayOf("*/*")) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(chat: ChatViewModel, onOpenSettings: () -> Unit, onPickModel: () -> Unit) {
    val messages by chat.messages.collectAsStateWithLifecycle()
    val profile by chat.profile.collectAsStateWithLifecycle()
    val busy by chat.busy.collectAsStateWithLifecycle()
    val modelStatus by chat.modelStatus.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.text) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(profile.name) },
                actions = {
                    IconButton(onClick = onPickModel, enabled = !busy) {
                        Icon(Icons.Filled.Memory, contentDescription = "Load model")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Text(
                    text = modelStatus,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message ${profile.name}") },
                        maxLines = 4,
                    )
                    IconButton(
                        onClick = {
                            chat.send(input)
                            input = ""
                        },
                        enabled = input.isNotBlank() && !busy,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                }
            }
        },
    ) { padding ->
        if (messages.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Say hello to ${profile.name}.", style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { MessageBubble(it) }
            }
        }
    }
}

@Composable
fun MessageBubble(message: ChatMessage) {
    val fromUser = message.role == ROLE_USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (fromUser) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Text(
                text = message.text.ifEmpty { "..." },
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(chat: ChatViewModel, onBack: () -> Unit) {
    val savedProfile by chat.profile.collectAsStateWithLifecycle()
    val s by chat.settings.collectAsStateWithLifecycle()
    val modelStatus by chat.modelStatus.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf(savedProfile.name) }
    var personality by rememberSaveable { mutableStateOf(savedProfile.personality) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionTitle("Profile")
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = personality,
                onValueChange = { personality = it },
                label = { Text("Personality") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    chat.saveProfile(
                        CompanionProfile(
                            name = name.trim(),
                            personality = personality.ifBlank { CompanionProfile.DEFAULT_PERSONALITY },
                        ),
                    )
                },
                enabled = name.isNotBlank(),
            ) {
                Text("Save profile")
            }

            SectionTitle("Model")
            Text(modelStatus, style = MaterialTheme.typography.labelMedium)
            SettingSlider(
                title = "Threads",
                valueText = "${s.threads}",
                description = "CPU threads for the model. Your G99 has 2 fast and 6 slower cores: " +
                    "try 2 (fast cores only), 4 and 6. The model reloads when you let go.",
                value = s.threads.toFloat(),
                range = 1f..8f,
                steps = 6,
                onChange = { chat.changeSettings(s.copy(threads = it.roundToInt())) },
                onFinished = { chat.applyModelSettings() },
            )
            SettingSlider(
                title = "Context length",
                valueText = "${s.contextTokens}",
                description = "How much of the chat the model can see at once. Larger uses more memory. " +
                    "The model reloads when you let go.",
                value = s.contextTokens / 256f,
                range = 2f..16f,
                steps = 13,
                onChange = { chat.changeSettings(s.copy(contextTokens = it.roundToInt() * 256)) },
                onFinished = { chat.applyModelSettings() },
            )

            SectionTitle("Generation")
            SettingSlider(
                title = "Temperature",
                valueText = "%.2f".format(s.temperature),
                description = "Higher values give more varied replies. Lower values are more focused. " +
                    "0 always picks the most likely word.",
                value = s.temperature,
                range = 0f..2f,
                steps = 0,
                onChange = { chat.changeSettings(s.copy(temperature = it)) },
            )
            SettingSlider(
                title = "Top-K",
                valueText = "${s.topK}",
                description = "Only the K most likely words are considered. 0 turns this off.",
                value = s.topK.toFloat(),
                range = 0f..100f,
                steps = 0,
                onChange = { chat.changeSettings(s.copy(topK = it.roundToInt())) },
            )
            SettingSlider(
                title = "Top-P",
                valueText = "%.2f".format(s.topP),
                description = "Words are considered until their combined chance reaches this value. " +
                    "1 turns this off.",
                value = s.topP,
                range = 0.05f..1f,
                steps = 0,
                onChange = { chat.changeSettings(s.copy(topP = it)) },
            )
            SettingSlider(
                title = "Repetition penalty",
                valueText = "%.2f".format(s.repeatPenalty),
                description = "Discourages repeating the same words. 1 turns this off.",
                value = s.repeatPenalty,
                range = 1f..1.5f,
                steps = 0,
                onChange = { chat.changeSettings(s.copy(repeatPenalty = it)) },
            )
            SettingSlider(
                title = "Max reply length",
                valueText = "${s.maxReplyTokens} tokens",
                description = "The longest a single reply can be. Roughly 0.75 words per token.",
                value = s.maxReplyTokens / 64f,
                range = 1f..16f,
                steps = 14,
                onChange = { chat.changeSettings(s.copy(maxReplyTokens = it.roundToInt() * 64)) },
            )

            OutlinedButton(
                onClick = {
                    chat.changeSettings(InferenceSettings())
                    chat.applyModelSettings()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset to defaults")
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SettingSlider(
    title: String,
    valueText: String,
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
    onFinished: (() -> Unit)? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(valueText, style = MaterialTheme.typography.titleMedium)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            onValueChangeFinished = onFinished,
        )
        Text(description, style = MaterialTheme.typography.bodySmall)
    }
}
