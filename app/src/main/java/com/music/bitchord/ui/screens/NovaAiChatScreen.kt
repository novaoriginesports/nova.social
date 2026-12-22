package com.music.bitchord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.collect
import com.music.bitchord.BuildConfig
import com.music.bitchord.ai.NovaAiMessage
import com.music.bitchord.ai.NovaAiModelCatalog
import com.music.bitchord.ai.NovaChatState
import com.music.bitchord.ai.NovaModelDownloadManager
import com.music.bitchord.ai.NovaModelDownloadState
import com.music.bitchord.ai.NativeLlamaNovaChatEngine
import java.io.File
import com.music.bitchord.ai.NovaAiChatHistory
import com.music.bitchord.ai.NovaOnlineGatewaySource
import com.music.bitchord.ai.NovaAiMusicStudio
import com.music.bitchord.ai.NovaAiPlaylistDraft
import com.music.bitchord.ai.NovaAiPlaylistChangePlan
import com.music.bitchord.data.model.UserPlaylist
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * NOVA AI chat surface. Online streaming uses the NOVA-managed gateway when a
 * public HTTPS URL is supplied at build time. Opening chat never downloads a model.
 */
@Composable
fun NovaAiChatScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var prompt by rememberSaveable { mutableStateOf("") }
    var chatMessages by remember(context) { mutableStateOf(NovaAiChatHistory.load(context)) }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val gatewayUrl = BuildConfig.NOVA_AI_GATEWAY_URL
    val model = NovaAiModelCatalog.qwen25_05bInstructQ4Km
    val downloadManager = remember(context) { NovaModelDownloadManager(context) }
    val downloadState by downloadManager.state.collectAsState()
    val localEngine = remember { NativeLlamaNovaChatEngine() }
    val localEngineState by localEngine.state.collectAsState()
    var localModelFile by remember(context) { mutableStateOf<File?>(null) }
    var studioPrompt by rememberSaveable { mutableStateOf("") }
    var studioDjMode by rememberSaveable { mutableStateOf(false) }
    var studioBusy by remember { mutableStateOf(false) }
    var studioStatus by remember { mutableStateOf<String?>(null) }
    var studioDraft by remember { mutableStateOf<NovaAiPlaylistDraft?>(null) }
    var studioSaved by remember { mutableStateOf(false) }
    var userPlaylists by remember { mutableStateOf<List<UserPlaylist>>(emptyList()) }
    var selectedPlaylist by remember { mutableStateOf<UserPlaylist?>(null) }
    var playlistMenuExpanded by remember { mutableStateOf(false) }
    var editInstruction by rememberSaveable { mutableStateOf("") }
    var editBusy by remember { mutableStateOf(false) }
    var editStatus by remember { mutableStateOf<String?>(null) }
    var editPlan by remember { mutableStateOf<NovaAiPlaylistChangePlan?>(null) }
    var editApplied by remember { mutableStateOf(false) }
    LaunchedEffect(downloadManager) {
        localModelFile = downloadManager.refreshInstalledModel(model)
    }
    LaunchedEffect(downloadState) {
        if (downloadState is NovaModelDownloadState.Ready) {
            localModelFile = (downloadState as NovaModelDownloadState.Ready).file
        }
    }
    val localReady = localEngineState is NovaChatState.Ready
    val chatAvailable = localReady || gatewayUrl.isNotBlank()
    val httpClient = remember { HttpClient(OkHttp) }
    val onlineSource = remember(gatewayUrl, httpClient) {
        NovaOnlineGatewaySource(gatewayUrl, httpClient)
    }
    DisposableEffect(httpClient) {
        onDispose { httpClient.close() }
    }
    val background = MaterialTheme.colorScheme.background
    val accent = Color(0xFFB89AFF)

    Surface(modifier = modifier.fillMaxSize(), color = background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFF211638),
                            background,
                            background,
                        ),
                    ),
                )
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "NOVA AI",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        text = "Your personal music companion",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("NOVA LOCAL · OFFLINE MODEL", fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text(
                        "Qwen 2.5 0.5B · Q4_K_M · about 469 MiB download · Apache-2.0",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    when (val state = downloadState) {
                        is NovaModelDownloadState.Downloading -> {
                            val received = state.receivedBytes / (1024 * 1024)
                            val total = state.totalBytes / (1024 * 1024)
                            Text("Downloading model: $received / $total MiB", style = MaterialTheme.typography.bodySmall)
                        }
                        is NovaModelDownloadState.Failed -> Text(state.reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        is NovaModelDownloadState.Ready -> Text("Model downloaded and checksum verified.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                        NovaModelDownloadState.Idle -> Text("Download once to use NOVA AI without internet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    when (localEngineState) {
                        NovaChatState.Loading -> Text("Loading model into memory…", style = MaterialTheme.typography.bodySmall)
                        NovaChatState.Ready -> Text("NOVA Local is loaded in RAM.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                        is NovaChatState.Failed -> Text((localEngineState as NovaChatState.Failed).reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        else -> Unit
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = downloadState !is NovaModelDownloadState.Downloading && localEngineState !is NovaChatState.Loading,
                            onClick = {
                                scope.launch {
                                    val file = localModelFile
                                    if (localReady) {
                                        localEngine.unloadModel()
                                    } else if (file != null) {
                                        localEngine.loadModel(file.absolutePath)
                                    } else {
                                        val result = downloadManager.download(model)
                                        localModelFile = result.getOrNull()
                                    }
                                }
                            },
                        ) {
                            Text(when {
                                localReady -> "Unload model"
                                localModelFile != null -> "Load offline model"
                                downloadState is NovaModelDownloadState.Downloading -> "Downloading…"
                                else -> "Download offline model"
                            })
                        }
                        if (localModelFile != null) {
                            TextButton(
                                enabled = !localReady && localEngineState !is NovaChatState.Loading,
                                onClick = {
                                    downloadManager.deleteModel(model.id)
                                    localModelFile = null
                                },
                            ) { Text("Delete model") }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("NOVA AI MUSIC STUDIO", fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
                            Text("Create a real YouTube Music playlist from a vibe or DJ brief.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = accent)
                    }
                    OutlinedTextField(
                        value = studioPrompt,
                        onValueChange = { studioPrompt = it.take(500); studioDraft = null; studioSaved = false },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Describe your music vibe") },
                        placeholder = { Text("e.g. Hindi indie for a midnight drive, smooth energy build") },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !studioBusy,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(enabled = !studioBusy, onClick = { studioDjMode = false; studioDraft = null; studioSaved = false }) {
                            Text(if (!studioDjMode) "✓ AI Playlist" else "AI Playlist")
                        }
                        TextButton(enabled = !studioBusy, onClick = { studioDjMode = true; studioDraft = null; studioSaved = false }) {
                            Text(if (studioDjMode) "✓ AI DJ Set" else "AI DJ Set")
                        }
                    }
                    Button(
                        enabled = !studioBusy && studioPrompt.trim().length >= 3 && chatAvailable,
                        onClick = {
                            studioBusy = true
                            studioStatus = "Starting NOVA Music Studio…"
                            studioDraft = null
                            studioSaved = false
                            scope.launch {
                                try {
                                    studioDraft = NovaAiMusicStudio.generatePlaylist(
                                        prompt = studioPrompt,
                                        djSet = studioDjMode,
                                        useLocalModel = localReady,
                                        localEngine = localEngine,
                                        onlineSource = onlineSource,
                                        onProgress = { studioStatus = it },
                                    )
                                    studioStatus = "Matched tracks are ready. Review them before saving."
                                } catch (failure: Exception) {
                                    if (failure is CancellationException) throw failure
                                    studioStatus = failure.message ?: "Could not build the playlist."
                                } finally {
                                    studioBusy = false
                                }
                            }
                        },
                    ) {
                        if (studioBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text(if (studioDjMode) "Build DJ set" else "Create playlist")
                    }
                    studioStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    studioDraft?.let { draft ->
                        Text(draft.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text("${draft.songs.size} tracks matched in YouTube Music", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        draft.songs.take(8).forEachIndexed { index, song ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${index + 1}.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                                Column(Modifier.weight(1f)) {
                                    Text(song.title, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                    Text(song.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                        if (draft.songs.size > 8) Text("…and ${draft.songs.size - 8} more tracks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (draft.unmatched.isNotEmpty()) Text("${draft.unmatched.size} suggestions could not be matched and will not be added.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Button(
                            enabled = !studioBusy && !studioSaved,
                            onClick = {
                                studioBusy = true
                                scope.launch {
                                    try {
                                        NovaAiMusicStudio.savePrivatePlaylist(draft).fold(
                                            onSuccess = {
                                                studioSaved = true
                                                studioStatus = "Saved as a private playlist in your YouTube Music library."
                                            },
                                            onFailure = { studioStatus = it.message ?: "Playlist could not be saved. Check YouTube Music sign-in." },
                                        )
                                    } finally {
                                        studioBusy = false
                                    }
                                }
                            },
                        ) { Text(if (studioSaved) "Saved privately ✓" else "Save private playlist") }
                    }
                    if (!chatAvailable) Text(
                        "Load NOVA Local above or configure NOVA Online to use Music Studio.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("NOVA AI PLAYLIST EDITOR", fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
                    Text("Ask NOVA to add or remove songs from one of your existing playlists. Nothing changes until you approve the preview.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box {
                        TextButton(
                            enabled = !editBusy,
                            onClick = {
                                if (userPlaylists.isEmpty()) {
                                    editBusy = true
                                    scope.launch {
                                        NovaAiMusicStudio.loadUserPlaylists().fold(
                                            onSuccess = { loaded ->
                                                userPlaylists = loaded
                                                selectedPlaylist = loaded.firstOrNull()
                                                editStatus = if (loaded.isEmpty()) "No editable YouTube Music playlists were found." else "Choose a playlist to edit."
                                            },
                                            onFailure = { editStatus = it.message ?: "Could not load playlists. Check sign-in." },
                                        )
                                        editBusy = false
                                    }
                                } else playlistMenuExpanded = true
                            },
                        ) { Text(selectedPlaylist?.title ?: if (userPlaylists.isEmpty()) "Load my playlists" else "Choose playlist") }
                        DropdownMenu(expanded = playlistMenuExpanded, onDismissRequest = { playlistMenuExpanded = false }) {
                            userPlaylists.forEach { playlist ->
                                DropdownMenuItem(
                                    text = { Text(playlist.title, maxLines = 1) },
                                    onClick = {
                                        selectedPlaylist = playlist
                                        editPlan = null
                                        editApplied = false
                                        playlistMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = editInstruction,
                        onValueChange = { editInstruction = it.take(500); editPlan = null; editApplied = false },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("What should change?") },
                        placeholder = { Text("e.g. remove slow songs and add more upbeat Hindi tracks") },
                        minLines = 2,
                        maxLines = 4,
                        enabled = !editBusy,
                    )
                    Button(
                        enabled = !editBusy && chatAvailable && selectedPlaylist != null && editInstruction.trim().length >= 3,
                        onClick = {
                            val target = selectedPlaylist ?: return@Button
                            editBusy = true
                            editPlan = null
                            editApplied = false
                            scope.launch {
                                try {
                                    editPlan = NovaAiMusicStudio.previewPlaylistChanges(
                                        playlist = target,
                                        instruction = editInstruction,
                                        useLocalModel = localReady,
                                        localEngine = localEngine,
                                        onlineSource = onlineSource,
                                        onProgress = { editStatus = it },
                                    )
                                    editStatus = "Review the proposed changes below. Your playlist has not been changed."
                                } catch (failure: Exception) {
                                    if (failure is CancellationException) throw failure
                                    editStatus = failure.message ?: "Could not prepare playlist changes."
                                } finally {
                                    editBusy = false
                                }
                            }
                        },
                    ) {
                        if (editBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text("Preview changes")
                    }
                    editStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    editPlan?.let { plan ->
                        Text("${plan.playlist.title} · ${plan.totalExistingSongs} current tracks", fontWeight = FontWeight.SemiBold)
                        Text("Add ${plan.addSongs.size} · Remove ${plan.removeSongs.size}", color = MaterialTheme.colorScheme.primary)
                        plan.addSongs.take(5).forEach { Text("+ ${it.title} — ${it.artist}", style = MaterialTheme.typography.bodySmall) }
                        plan.removeSongs.take(5).forEach { Text("− ${it.title} — ${it.artist}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                        if (plan.unmatched.isNotEmpty()) Text("${plan.unmatched.size} requested additions could not be matched and will not be added.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        Button(
                            enabled = !editBusy && !editApplied && (plan.addSongs.isNotEmpty() || plan.removeSongs.isNotEmpty()),
                            onClick = {
                                editBusy = true
                                scope.launch {
                                    NovaAiMusicStudio.applyPlaylistChanges(plan).fold(
                                        onSuccess = { message ->
                                            editApplied = true
                                            editStatus = message
                                        },
                                        onFailure = { failure ->
                                            editStatus = failure.message ?: "Playlist update failed. Check YouTube Music sign-in."
                                        },
                                    )
                                    editBusy = false
                                }
                            },
                        ) { Text(if (editApplied) "Changes applied ✓" else "Apply changes") }
                    }
                    if (!chatAvailable) Text("Load NOVA Local above or configure NOVA Online to edit playlists.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (chatMessages.isNotEmpty()) {
                    TextButton(
                        enabled = !sending,
                        onClick = {
                            chatMessages = emptyList()
                            NovaAiChatHistory.clear(context)
                            sendError = null
                        },
                    ) { Text("Clear") }
                }
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(accent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = accent,
                    )
                }
            }

            Spacer(Modifier.size(24.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(76.dp)
                            .background(accent.copy(alpha = 0.14f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Text(
                        text = "Meet your music AI",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Ask for moods, artists, playlists and music discovery ideas.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (chatMessages.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    chatMessages.forEach { message ->
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (message.role == "user") accent.copy(alpha = 0.18f)
                                else MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = message.content.ifBlank { "…" },
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
            sendError?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (gatewayUrl.isBlank() && !localReady) {
                Text(
                    "NOVA online gateway is awaiting deployment. Download and load NOVA Local above for offline chat; no provider key is needed in the app.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                enabled = chatAvailable && !sending,
                placeholder = { Text("Message NOVA AI…") },
                trailingIcon = {
                    IconButton(
                        enabled = chatAvailable && prompt.isNotBlank() && !sending,
                        onClick = {
                            val userText = prompt.trim()
                            if (userText.isNotEmpty()) {
                                if (userText.length > 16_000) {
                                    sendError = "Message is too long. Keep it under 16,000 characters."
                                } else {
                                    prompt = ""
                                    sendError = null
                                    val history = (chatMessages + NovaAiMessage("user", userText)).takeLast(40)
                                    chatMessages = history + NovaAiMessage("assistant", "")
                                    NovaAiChatHistory.save(context, history)
                                    sending = true
                                    scope.launch {
                                    try {
                                        val responseFlow = if (localReady) {
                                            val localPrompt = buildString {
                                                append("<|im_start|>system\nYou are NOVA AI, a helpful and accurate music companion. Be clear, honest, and concise.\n<|im_end|>\n")
                                                history.takeLast(10).forEach { message ->
                                                    append("<|im_start|>")
                                                    append(message.role)
                                                    append("\n")
                                                    append(message.content)
                                                    append("<|im_end|>\n")
                                                }
                                                append("<|im_start|>assistant\n")
                                            }
                                            localEngine.streamReply(localPrompt)
                                        } else {
                                            onlineSource.streamReply(history)
                                        }
                                        responseFlow.collect { token ->
                                            val last = chatMessages.lastOrNull()
                                            if (last?.role == "assistant") {
                                                chatMessages = chatMessages.dropLast(1) +
                                                    last.copy(content = last.content + token)
                                            }
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        sendError = failure.message ?: "NOVA AI request failed."
                                        if (chatMessages.lastOrNull()?.let { it.role == "assistant" && it.content.isBlank() } == true) {
                                            chatMessages = chatMessages.dropLast(1)
                                        }
                                    } finally {
                                        NovaAiChatHistory.save(context, chatMessages)
                                        sending = false
                                    }
                                    }
                                }
                            }
                        },
                    ) {
                        if (sending) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Send, contentDescription = "Send message")
                        }
                    }
                },
                shape = RoundedCornerShape(24.dp),
                singleLine = true,
            )
            Text(
                text = if (localReady) "NOVA LOCAL · OFFLINE" else if (gatewayUrl.isBlank()) "DOWNLOAD MODEL FOR OFFLINE CHAT" else "NOVA ONLINE",
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 24.dp, top = 8.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                letterSpacing = 1.2.sp,
            )
        }
    }
}
