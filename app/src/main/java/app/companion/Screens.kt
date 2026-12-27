package app.companion

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PostAdd
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.foundation.clickable
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.RadioButton
import androidx.compose.material.icons.outlined.Mic
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TheaterComedy
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SCREEN_CHAT = "chat"
private const val SCREEN_SETTINGS = "settings"
private const val SCREEN_MODELS = "models"
private const val SCREEN_CHARACTERS = "characters"
private const val SCREEN_EDITOR = "editor"
private const val NEW_CHARACTER = -1L

@Composable
fun CompanionApp(chat: ChatViewModel) {
    var screen by rememberSaveable { mutableStateOf(SCREEN_CHAT) }
    var editingId by rememberSaveable { mutableStateOf(NEW_CHARACTER) }
    val context = LocalContext.current
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) chat.importModel(uri)
    }
    val importCard = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) chat.importCard(uri)
    }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            chat.setDownloadFolder(uri.toString())
        }
    }

    when (screen) {
        SCREEN_SETTINGS -> SettingsScreen(
            chat,
            onBack = { screen = SCREEN_CHAT },
            onChooseFolder = { chooseFolder.launch(null) },
        )
        SCREEN_MODELS -> ModelsScreen(
            chat,
            onBack = { screen = SCREEN_CHAT },
            onImport = { importFile.launch(arrayOf("*/*")) },
        )
        SCREEN_CHARACTERS -> CharactersScreen(
            chat = chat,
            onBack = { screen = SCREEN_CHAT },
            onEdit = { id ->
                editingId = id
                screen = SCREEN_EDITOR
            },
            onNew = {
                editingId = NEW_CHARACTER
                screen = SCREEN_EDITOR
            },
            onImport = { importCard.launch(arrayOf("*/*")) },
            onChat = { screen = SCREEN_CHAT },
        )
        SCREEN_EDITOR -> CharacterEditor(
            chat = chat,
            editingId = editingId,
            onBack = { screen = SCREEN_CHARACTERS },
        )
        else -> ChatScreen(
            chat = chat,
            onOpenModels = { screen = SCREEN_MODELS },
            onOpenCharacters = { screen = SCREEN_CHARACTERS },
            onOpenSettings = { screen = SCREEN_SETTINGS },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    chat: ChatViewModel,
    onOpenModels: () -> Unit,
    onOpenCharacters: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val messages by chat.messages.collectAsStateWithLifecycle()
    val activeCharacter by chat.activeCharacter.collectAsStateWithLifecycle()
    val profile by chat.profile.collectAsStateWithLifecycle()
    val busy by chat.busy.collectAsStateWithLifecycle()
    val modelStatus by chat.modelStatus.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var showChats by rememberSaveable { mutableStateOf(false) }
    val voiceState by chat.voiceChat.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) chat.toggleVoiceChat()
    }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, messages.lastOrNull()?.text) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    if (showChats) {
        ChatPanel(chat) { showChats = false }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(activeCharacter?.name ?: profile.name) },
                actions = {
                    IconButton(onClick = onOpenModels) {
                        Icon(Icons.Outlined.Memory, contentDescription = "Models")
                    }
                    IconButton(onClick = onOpenCharacters) {
                        Icon(Icons.Outlined.TheaterComedy, contentDescription = "Characters")
                    }
                    IconButton(onClick = { showChats = true }) {
                        Icon(Icons.Outlined.Forum, contentDescription = "Chats")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                Text(
                    text = when (voiceState) {
                        VoiceChatState.OFF -> modelStatus
                        VoiceChatState.LOADING -> "Loading voice models..."
                        VoiceChatState.LISTENING -> "Listening. Pause when you're done talking."
                        VoiceChatState.THINKING -> "Thinking..."
                        VoiceChatState.SPEAKING -> "Speaking..."
                    },
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = {
                            input = it
                            // Typing a new message stops the reply being read aloud.
                            if (it.isNotEmpty()) chat.stopSpeaking()
                        },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message ${profile.name}") },
                        maxLines = 4,
                    )
                    IconButton(onClick = {
                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        if (voiceState != VoiceChatState.OFF || granted) {
                            chat.toggleVoiceChat()
                        } else {
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }) {
                        Icon(
                            Icons.Outlined.Mic,
                            contentDescription = "Voice chat",
                            tint = if (voiceState != VoiceChatState.OFF) MaterialTheme.colorScheme.primary
                            else LocalContentColor.current,
                        )
                    }
                    IconButton(
                        onClick = {
                            chat.stopSpeaking()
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
                items(messages, key = { it.id }) { MessageBubble(it, chat, messages, busy) }
            }
        }
    }
}

@Composable
fun MessageBubble(message: ChatMessage, chat: ChatViewModel, shown: List<ChatMessage>, busy: Boolean) {
    val context = LocalContext.current
    val fromUser = message.role == ROLE_USER
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val speaking by chat.speaking.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (fromUser) Alignment.End else Alignment.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (fromUser) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Text(
                text = styledReply(message.text.ifEmpty { "..." }),
                modifier = Modifier.padding(12.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ActionIcon(Icons.Outlined.ContentCopy, "Copy") {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("message", message.text))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }
            if (fromUser) {
                ActionIcon(Icons.Outlined.Edit, "Edit") {
                    draft = message.text
                    editing = true
                }
            } else {
                ActionIcon(Icons.Outlined.Refresh, "Regenerate", enabled = !busy) {
                    chat.regenerate(message, shown)
                }
                ActionIcon(Icons.Outlined.PostAdd, "Extend", enabled = !busy) {
                    chat.extend(message, shown)
                }
                ActionIcon(
                    icon = if (message.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    label = if (message.favorite) "Unfavorite" else "Favorite",
                    tint = if (message.favorite) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                ) { chat.toggleFavorite(message) }
                val reading = speaking == "m${message.id}"
                ActionIcon(
                    icon = if (reading) Icons.Outlined.Stop else Icons.Outlined.VolumeUp,
                    label = if (reading) "Stop reading" else "Read aloud",
                    tint = if (reading) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                ) { chat.toggleSpeak(message) }
            }
            ActionIcon(Icons.Outlined.Delete, "Delete") { confirmDelete = true }
        }
    }

    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edit message") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    chat.editMessage(message, draft, shown)
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this message?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    chat.deleteMessage(message.id)
                    confirmDelete = false
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ActionIcon(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    tint: Color = LocalContentColor.current,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(36.dp)) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp), tint = tint)
    }
}

// Roleplay markup: *action*, "dialogue", **bold**, (out of character).
private val MARKUP = Regex("""\*\*(.+?)\*\*|\*(.+?)\*|["“]([^"”\n]+)["”]|\(([^)\n]+)\)""")

@Composable
fun styledReply(text: String): AnnotatedString {
    val dialogue = MaterialTheme.colorScheme.primary
    val action = MaterialTheme.colorScheme.onSurfaceVariant
    return remember(text, dialogue, action) { buildStyled(text, dialogue, action) }
}

fun buildStyled(text: String, dialogue: Color, action: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in MARKUP.findAll(text)) {
        append(text.substring(last, m.range.first))
        val bold = m.groups[1]
        val act = m.groups[2]
        val say = m.groups[3]
        val ooc = m.groups[4]
        when {
            bold != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold.value) }
            act != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = action)) { append(act.value) }
            say != null -> withStyle(SpanStyle(color = dialogue, fontWeight = FontWeight.Medium)) {
                append("\u201C" + say.value + "\u201D")
            }
            ooc != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = action)) {
                append("(" + ooc.value + ")")
            }
        }
        last = m.range.last + 1
    }
    append(text.substring(last))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(chat: ChatViewModel, onBack: () -> Unit, onChooseFolder: () -> Unit) {
    val savedProfile by chat.profile.collectAsStateWithLifecycle()
    val s by chat.settings.collectAsStateWithLifecycle()
    val modelStatus by chat.modelStatus.collectAsStateWithLifecycle()
    val folder by chat.downloadFolder.collectAsStateWithLifecycle()
    val cacheBytes by chat.cacheBytes.collectAsStateWithLifecycle()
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

            SectionTitle("Voice")
            val voices by chat.ttsVoices.collectAsStateWithLifecycle()
            val chosenVoice by chat.ttsVoice.collectAsStateWithLifecycle()
            Text(
                "Voices for reading replies aloud, from your phone's text-to-speech engine. " +
                    "Female voices are listed first.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (voices.isEmpty()) {
                Text(
                    "No voices found. Turn on a text-to-speech engine in your phone's settings, then reopen this page.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            val sample = "Hi, I'm ${savedProfile.name}. This is how I sound."
            val piperVoice by chat.piperVoice.collectAsStateWithLifecycle()
            val installed by chat.voiceInstalled.collectAsStateWithLifecycle()
            val downloads by chat.voiceDownloads.collectAsStateWithLifecycle()
            val voiceNotice by chat.voiceNotice.collectAsStateWithLifecycle()
            Text("Voice for replies", style = MaterialTheme.typography.titleMedium)
            VoiceModelRow(
                title = "Phone voice",
                description = "Uses the voice built into your phone. Nothing to download.",
                ready = true,
                selected = piperVoice.isEmpty(),
                progress = null,
                onSelect = { chat.usePiperVoice("") },
                onDownload = {},
                onPreview = null,
            )
            VoiceModels.all.filter { it.kind == VoiceModel.Kind.SPEAK }.forEach { m ->
                VoiceModelRow(
                    title = m.title,
                    description = m.description,
                    ready = m.id in installed,
                    selected = piperVoice == m.id,
                    progress = downloads[m.id],
                    onSelect = { chat.usePiperVoice(m.id) },
                    onDownload = { chat.downloadVoice(m) },
                    onPreview = { chat.previewModel(m.id, sample) },
                )
            }
            Text("Voice chat", style = MaterialTheme.typography.titleMedium)
            Text(
                "Voice chat needs both of these models. Tap the mic in a chat to start talking.",
                style = MaterialTheme.typography.bodySmall,
            )
            VoiceModels.all.filter { it.kind != VoiceModel.Kind.SPEAK }.forEach { m ->
                VoiceModelRow(
                    title = m.title,
                    description = m.description,
                    ready = m.id in installed,
                    selected = false,
                    progress = downloads[m.id],
                    onSelect = null,
                    onDownload = { chat.downloadVoice(m) },
                    onPreview = null,
                )
            }
            if (voiceNotice.isNotEmpty()) {
                Text(voiceNotice, style = MaterialTheme.typography.bodySmall)
            }
            if (voices.isNotEmpty() && piperVoice.isEmpty()) {
                var voiceMenu by remember { mutableStateOf(false) }
                val chosen = voices.find { it.name == chosenVoice }
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ExposedDropdownMenuBox(
                        expanded = voiceMenu,
                        onExpandedChange = { voiceMenu = it },
                        modifier = Modifier.weight(1f),
                    ) {
                        OutlinedTextField(
                            value = chosen?.let { voiceTitle(it) } ?: "Choose a voice",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Voice") },
                            supportingText = {
                                if (chosen != null) Text(chosen.name, style = MaterialTheme.typography.labelSmall)
                            },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = voiceMenu) },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                        )
                        ExposedDropdownMenu(expanded = voiceMenu, onDismissRequest = { voiceMenu = false }) {
                            voices.forEach { v ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(voiceTitle(v), style = MaterialTheme.typography.bodyMedium)
                                            Text(v.name, style = MaterialTheme.typography.labelSmall)
                                        }
                                    },
                                    onClick = {
                                        chat.setVoice(v.name)
                                        voiceMenu = false
                                    },
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { chosen?.let { chat.previewVoice(it.name, sample) } },
                        enabled = chosen != null,
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = "Preview voice")
                    }
                }
            }

            SectionTitle("Downloads")
            Text(
                "Model folder: " + (folder?.let { Uri.parse(it).lastPathSegment ?: it } ?: "app storage"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onChooseFolder) { Text("Choose folder") }
                if (folder != null) {
                    OutlinedButton(onClick = { chat.setDownloadFolder(null) }) { Text("Use app storage") }
                }
            }
            Text(
                "Downloaded and added models are saved here. Pick a folder you can find in your file manager, " +
                    "such as Download.",
                style = MaterialTheme.typography.bodySmall,
            )

            SectionTitle("Model cache")
            Text(
                "Copy of the active model kept in the cache: " +
                    (if (cacheBytes > 0) formatSize(cacheBytes) else "empty"),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                "Models in app storage load in place, so they are not copied. Only models picked from a " +
                    "folder are copied, and deleting a model clears its copy.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = { chat.clearCache() }, modifier = Modifier.fillMaxWidth()) {
                Text("Clear model cache")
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(chat: ChatViewModel, onBack: () -> Unit, onImport: () -> Unit) {
    val installed by chat.installed.collectAsStateWithLifecycle()
    val activeName by chat.activeName.collectAsStateWithLifecycle()
    val downloads by chat.downloads.collectAsStateWithLifecycle()
    val busy by chat.busy.collectAsStateWithLifecycle()
    val status by chat.modelStatus.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    val tabs = listOf("Installed", "Catalog", "Hugging Face")

    LaunchedEffect(Unit) { chat.refreshInstalled() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Models") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = onImport, enabled = !busy) {
                        Icon(Icons.Filled.Add, contentDescription = "Add a model file")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                }
            }
            Text(
                status,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            when (tab) {
                0 -> InstalledTab(installed, activeName, busy, chat)
                1 -> CatalogTab(installed, downloads, chat)
                else -> HuggingFaceTab(installed, downloads, chat)
            }
        }
    }
}

@Composable
private fun InstalledTab(models: List<LocalModel>, activeName: String?, busy: Boolean, chat: ChatViewModel) {
    if (models.isEmpty()) {
        EmptyHint("No models yet. Download one from Catalog or Hugging Face, or add a .gguf file with +.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(models, key = { it.uri.toString() }) { item ->
            ModelCard(title = item.name, subtitle = formatSize(item.sizeBytes), description = "") {
                if (item.name == activeName) {
                    Text("Active", style = MaterialTheme.typography.labelLarge)
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { chat.activate(item) }, enabled = !busy) { Text("Load") }
                        OutlinedButton(onClick = { chat.deleteModel(item) }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogTab(installed: List<LocalModel>, downloads: Map<String, Float>, chat: ChatViewModel) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(CATALOG, key = { it.fileName }) { entry ->
            ModelCard(title = entry.title, subtitle = entry.approxSize, description = entry.description) {
                DownloadAction(entry.fileName, entry.url, installed, downloads, chat)
            }
        }
    }
}

@Composable
private fun HuggingFaceTab(installed: List<LocalModel>, downloads: Map<String, Float>, chat: ChatViewModel) {
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<RemoteRepo>>(emptyList()) }
    var files by remember { mutableStateOf<List<RemoteFile>>(emptyList()) }
    var openRepo by rememberSaveable { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (openRepo == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search, e.g. llama 3.2 gguf") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        scope.launch {
                            loading = true
                            message = ""
                            try {
                                results = withContext(Dispatchers.IO) { HuggingFace.search(query.trim()) }
                                if (results.isEmpty()) message = "No models found."
                            } catch (e: Exception) {
                                message = "Search failed: ${e.message}"
                            }
                            loading = false
                        }
                    },
                    enabled = query.isNotBlank() && !loading,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text("Search")
                }
            }
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(results, key = { it.id }) { repo ->
                    ModelCard(title = repo.id, subtitle = "${repo.downloads} downloads", description = "") {
                        OutlinedButton(
                            onClick = {
                                openRepo = repo.id
                                scope.launch {
                                    loading = true
                                    message = ""
                                    try {
                                        files = withContext(Dispatchers.IO) { HuggingFace.ggufFiles(repo.id) }
                                        if (files.isEmpty()) message = "This repo has no .gguf files."
                                    } catch (e: Exception) {
                                        message = "Couldn't open ${repo.id}: ${e.message}"
                                    }
                                    loading = false
                                }
                            },
                        ) {
                            Text("Show files")
                        }
                    }
                }
            }
        } else {
            OutlinedButton(onClick = { openRepo = null }) { Text("Back to results") }
            Text(openRepo ?: "", style = MaterialTheme.typography.titleMedium)
            if (message.isNotEmpty()) Text(message, style = MaterialTheme.typography.bodySmall)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(files, key = { it.path }) { file ->
                    val fileName = file.path.substringAfterLast('/')
                    ModelCard(title = file.path, subtitle = formatSize(file.sizeBytes), description = "") {
                        DownloadAction(
                            fileName,
                            HuggingFace.fileUrl(file.repoId, file.path),
                            installed,
                            downloads,
                            chat,
                        )
                    }
                }
            }
        }
        if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun DownloadAction(
    fileName: String,
    url: String,
    installed: List<LocalModel>,
    downloads: Map<String, Float>,
    chat: ChatViewModel,
) {
    val progress = downloads[fileName]
    when {
        progress != null && progress >= 0f -> {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            Text("Downloading ${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
        progress != null -> {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text("Downloading...", style = MaterialTheme.typography.labelMedium)
        }
        installed.any { it.name == fileName } -> {
            Text("Downloaded", style = MaterialTheme.typography.labelLarge)
        }
        else -> {
            Button(onClick = { chat.download(url, fileName) }) { Text("Download") }
        }
    }
}

@Composable
private fun ModelCard(
    title: String,
    subtitle: String,
    description: String,
    actions: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.labelMedium)
            if (description.isNotEmpty()) {
                Text(description, style = MaterialTheme.typography.bodySmall)
            }
            actions()
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
/** One voice model: radio to use it (when it is ready), then download, progress or preview. */
@Composable
private fun VoiceModelRow(
    title: String,
    description: String,
    ready: Boolean,
    selected: Boolean,
    progress: Float?,
    onSelect: (() -> Unit)?,
    onDownload: () -> Unit,
    onPreview: (() -> Unit)?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (onSelect != null) {
                RadioButton(selected = selected && ready, onClick = { if (ready) onSelect() }, enabled = ready)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Text(description, style = MaterialTheme.typography.labelSmall)
            }
            when {
                progress != null -> Text(
                    if (progress < 0) "..." else "${(progress * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                )
                ready && onPreview != null -> IconButton(onClick = onPreview) {
                    Icon(Icons.Outlined.PlayArrow, contentDescription = "Preview voice")
                }
                ready -> Text("Ready", style = MaterialTheme.typography.labelMedium)
                else -> Button(onClick = onDownload) { Text("Download") }
            }
        }
        if (progress != null && progress >= 0f) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun voiceTitle(v: VoiceOption): String =
    listOfNotNull(v.locale, v.female?.let { if (it) "Female" else "Male" }).joinToString(" · ")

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
