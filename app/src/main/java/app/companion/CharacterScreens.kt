package app.companion

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharactersScreen(
    chat: ChatViewModel,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onNew: () -> Unit,
    onImport: () -> Unit,
    onChat: () -> Unit,
) {
    val characters by chat.characters.collectAsStateWithLifecycle()
    val activeId by chat.activeCharacterId.collectAsStateWithLifecycle()
    val notice by chat.characterNotice.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { chat.refreshCharacters() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Characters") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    FilledTonalIconButton(
                        onClick = onImport,
                        modifier = Modifier.padding(end = 8.dp).size(40.dp),
                    ) {
                        Icon(Icons.Filled.FileUpload, contentDescription = "Import a Tavern card", modifier = Modifier.size(22.dp))
                    }
                    FilledTonalIconButton(
                        onClick = onNew,
                        modifier = Modifier.padding(end = 12.dp).size(40.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "New character", modifier = Modifier.size(22.dp))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Default companion", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (activeId == 0L) "Active" else "Your Profile settings",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = {
                            chat.selectCharacter(0L)
                            onChat()
                        }) {
                            Text("Chat")
                        }
                    }
                }
            }
            if (notice.isNotEmpty()) {
                item { Text(notice, style = MaterialTheme.typography.labelMedium) }
            }
            if (characters.isEmpty()) {
                item {
                    Text(
                        "No characters yet. Create one with +, or import a SillyTavern or TavernAI card " +
                            "(PNG or JSON) with the import icon.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            items(characters, key = { it.id }) { c ->
                CharacterCard(
                    chat = chat,
                    character = c,
                    active = c.id == activeId,
                    onChat = {
                        chat.selectCharacter(c.id)
                        onChat()
                    },
                    onEdit = { onEdit(c.id) },
                    onDelete = { chat.deleteCharacter(c.id) },
                )
            }
        }
    }
}

@Composable
private fun CharacterCard(
    chat: ChatViewModel,
    character: Character,
    active: Boolean,
    onChat: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AvatarImage(chat, character.id, 56.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(character.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (active) "Active" else character.description.ifBlank { "No description" },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onChat) { Text("Chat") }
                OutlinedButton(onClick = onEdit) { Text("Edit") }
                OutlinedButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CharacterEditor(chat: ChatViewModel, editingId: Long, onBack: () -> Unit) {
    val characters by chat.characters.collectAsStateWithLifecycle()
    val existing = characters.find { it.id == editingId }
    val id = remember(editingId) { if (editingId >= 0) editingId else chat.newCharacterId() }

    var name by rememberSaveable(id) { mutableStateOf(existing?.name ?: "") }
    var description by rememberSaveable(id) { mutableStateOf(existing?.description ?: "") }
    var personality by rememberSaveable(id) { mutableStateOf(existing?.personality ?: "") }
    var scenario by rememberSaveable(id) { mutableStateOf(existing?.scenario ?: "") }
    var firstMessage by rememberSaveable(id) { mutableStateOf(existing?.firstMessage ?: "") }
    var exampleDialogue by rememberSaveable(id) { mutableStateOf(existing?.exampleDialogue ?: "") }

    var newAvatar by remember(id) { mutableStateOf<ImageBitmap?>(null) }
    var newAvatarPng by remember(id) { mutableStateOf<ByteArray?>(null) }
    val savedAvatar by produceState<ImageBitmap?>(null, id) {
        value = withContext(Dispatchers.IO) {
            chat.avatarFile(id)?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }
        }
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val png = withContext(Dispatchers.IO) { encodeAvatar(context, uri) }
                newAvatarPng = png
                newAvatar = BitmapFactory.decodeByteArray(png, 0, png.size)?.asImageBitmap()
            }
        }
    }

    val shownAvatar = newAvatar ?: savedAvatar

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (editingId >= 0) "Edit character" else "New character") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            chat.saveCharacter(
                                Character(
                                    id = id,
                                    name = name.trim(),
                                    description = description.trim(),
                                    personality = personality.trim(),
                                    scenario = scenario.trim(),
                                    firstMessage = firstMessage.trim(),
                                    exampleDialogue = exampleDialogue.trim(),
                                ),
                                newAvatarPng,
                            )
                            onBack()
                        },
                        enabled = name.isNotBlank(),
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = "Save character")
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
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(120.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { pickAvatar.launch(arrayOf("image/*")) },
                contentAlignment = Alignment.Center,
            ) {
                val shown = shownAvatar
                if (shown != null) {
                    Image(
                        bitmap = shown,
                        contentDescription = "Avatar",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Icon(Icons.Filled.Person, contentDescription = "Add avatar", modifier = Modifier.size(56.dp))
                }
            }
            Text("Tap to choose an avatar", style = MaterialTheme.typography.labelMedium)

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name (required)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text("Description") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = personality,
                onValueChange = { personality = it },
                label = { Text("Personality") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = scenario,
                onValueChange = { scenario = it },
                label = { Text("Scenario") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = firstMessage,
                onValueChange = { firstMessage = it },
                label = { Text("First message") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = exampleDialogue,
                onValueChange = { exampleDialogue = it },
                label = { Text("Example dialogue") },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Use {{char}} for the character's name and {{user}} for yours.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** A round avatar, or a placeholder icon when the character has no picture. */
@Composable
fun AvatarImage(chat: ChatViewModel, characterId: Long, size: Dp) {
    val bitmap by produceState<ImageBitmap?>(null, characterId) {
        value = withContext(Dispatchers.IO) {
            chat.avatarFile(characterId)?.let { BitmapFactory.decodeFile(it.absolutePath)?.asImageBitmap() }
        }
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val shown = bitmap
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(Icons.Filled.Person, contentDescription = null, modifier = Modifier.size(size / 2))
        }
    }
}
