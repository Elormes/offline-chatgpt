package com.pocket.assistant.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocket.assistant.AssistantViewModel
import com.pocket.assistant.core.Llm
import com.pocket.assistant.core.ModelState
import com.pocket.assistant.core.MusicLauncher
import com.pocket.assistant.hidden.HiddenScreenBridge

@Composable
fun AssistantApp(
    vm: AssistantViewModel,
    onStartSpeech: ((String) -> Unit) -> Unit
) {
    val tab by vm.tab.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val modelState by vm.modelState.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val selectedTab = tab.coerceIn(0, 3)
    val screenTitle = when (selectedTab) {
        0 -> "Assistant"
        1 -> "Models"
        2 -> "Connected Apps"
        else -> "Settings"
    }

    PocketAssistantTheme(accentKey = settings.accentColor) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = true,
            drawerContent = {
                ModalDrawerSheet {
                    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                        Text("OFFLINE", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("Your personal assistant", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(24.dp))
                        TextButton(
                            onClick = {
                                scope.launch { drawerState.close() }
                                vm.newConversation()
                                vm.selectTab(0)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("+   New conversation", modifier = Modifier.fillMaxWidth()) }
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("WORKSPACE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
                        NavigationDrawerItem(
                            label = { Text("Assistant") },
                            selected = selectedTab == 0,
                            onClick = {
                                scope.launch { drawerState.close() }
                                vm.selectTab(0)
                            }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("MANAGE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp, top = 8.dp))
                        NavigationDrawerItem(
                            label = { Text("Models") },
                            selected = selectedTab == 1,
                            onClick = {
                                scope.launch { drawerState.close() }
                                vm.selectTab(1)
                            }
                        )
                        NavigationDrawerItem(
                            label = { Text("Connected Apps") },
                            selected = selectedTab == 2,
                            onClick = {
                                scope.launch { drawerState.close() }
                                vm.selectTab(2)
                            }
                        )
                        NavigationDrawerItem(
                            label = { Text("Settings") },
                            selected = selectedTab == 3,
                            onClick = {
                                scope.launch { drawerState.close() }
                                vm.selectTab(3)
                            }
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Text("Private by design", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
        ) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { scope.launch { drawerState.open() } }) {
                            Text("☰", style = MaterialTheme.typography.headlineSmall)
                        }
                        Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(screenTitle, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text("OFFLINE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            when (modelState) {
                                is ModelState.Ready -> "READY"
                                is ModelState.Downloading, is ModelState.Loading -> "BUSY"
                                is ModelState.Error -> "ERROR"
                                ModelState.Idle -> "LOCAL"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    AnimatedContent(
                        targetState = selectedTab,
                        modifier = Modifier.weight(1f),
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(180)) +
                                slideInHorizontally(animationSpec = tween(220), initialOffsetX = { it / 14 })) togetherWith
                                (fadeOut(animationSpec = tween(120)) +
                                    slideOutHorizontally(animationSpec = tween(180), targetOffsetX = { -it / 18 }))
                        },
                        label = "screen-transition"
                    ) { destination ->
                        when (destination) {
                            0 -> AssistantTab(vm, modelState, onStartSpeech)
                            1 -> ModelTab(vm, modelState)
                            2 -> ConnectedAppsTab(vm)
                            else -> SettingsTab(vm)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistantTab(
    vm: AssistantViewModel,
    modelState: ModelState,
    onStartSpeech: ((String) -> Unit) -> Unit
) {
    var input by remember { mutableStateOf("") }
    val messages by vm.chatMessages.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val session by vm.conversationSession.collectAsStateWithLifecycle()
    val draft by vm.conversationDraft.collectAsStateWithLifecycle()
    val reviewItem by vm.conversationReviewItem.collectAsStateWithLifecycle()
    var conversationTarget by remember { mutableStateOf("") }
    var conversationPackage by remember { mutableStateOf("com.instagram.android") }
    var autoReply by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size, busy) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Card(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Conversation mode", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Follow one selected chat through its active notification. The app package and notification title must match exactly. Replies are sent only through that same notification's quick-reply action. Notification access and a loaded model are required.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = conversationTarget,
                    onValueChange = { conversationTarget = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Friend / conversation name") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = conversationPackage,
                    onValueChange = { conversationPackage = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Messaging app package") },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = autoReply, onCheckedChange = { autoReply = it }, enabled = !session.active)
                    Text(if (autoReply) "Auto-reply (max 8 replies)" else "Review every reply", style = MaterialTheme.typography.bodySmall)
                }
                Text(session.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (draft != null) {
                    Text("Incoming: ${draft!!.incomingText}", style = MaterialTheme.typography.bodySmall)
                    Text("Suggested reply: ${draft!!.replyText}", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.approveConversationDraft() }) { Text("Approve & send") }
                        OutlinedButton(onClick = { vm.skipConversationDraft() }) { Text("Skip") }
                    }
                }
                if (reviewItem != null) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("Needs your personal review", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "AI-HUB detected a sensitive or consequential message. It did not create or send a reply.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text("Incoming: ${reviewItem!!.incomingText}", style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = { vm.dismissConversationReview() }) {
                                Text("Dismiss review item")
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (session.active) {
                        OutlinedButton(onClick = { vm.stopConversation() }) { Text("Stop session") }
                    } else {
                        Button(
                            onClick = { vm.startConversation(conversationTarget, conversationPackage, autoReply) },
                            enabled = conversationTarget.isNotBlank() && conversationPackage.isNotBlank() && modelState is ModelState.Ready
                        ) { Text("Start session") }
                    }
                }
            }
        }
        if (messages.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 18.dp)
                ) {
                    Text("What can I help with?", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Text("Ask anything, or tell me what you want your phone to do.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { input = "Tell me something interesting about space." }) { Text("Explore an idea") }
                    OutlinedButton(onClick = { input = "What can you help me do on this phone?" }) { Text("Explore phone actions") }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(vertical = 14.dp)
            ) {
                items(messages, key = { it.id }) { message ->
                    AnimatedVisibility(visible = true, enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 5 }) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (message.isUser) Arrangement.End else Arrangement.Start
                        ) {
                            Surface(
                                color = if (message.isUser) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(
                                    topStart = 20.dp, topEnd = 20.dp,
                                    bottomEnd = if (message.isUser) 6.dp else 20.dp,
                                    bottomStart = if (message.isUser) 20.dp else 6.dp
                                ),
                                border = if (message.isUser) null else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.widthIn(max = 320.dp).animateContentSize()
                            ) {
                                Text(message.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                            }
                        }
                    }
                }
                item {
                    AnimatedVisibility(visible = busy, enter = fadeIn(tween(160)) + slideInVertically(tween(180)) { it / 3 }) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(18.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text("Thinking", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                        }
                    }
                }
            }
        }

        if (modelState !is ModelState.Ready) {
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text(
                    when (modelState) {
                        ModelState.Idle -> "No model loaded  ·  Open Models"
                        is ModelState.Downloading -> "Downloading model  ·  ${modelState.doneMb} / ${modelState.totalMb} MB"
                        is ModelState.Loading -> "Loading your model…"
                        is ModelState.Error -> modelState.message
                        is ModelState.Ready -> ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(26.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth().animateContentSize()
        ) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Message your assistant") },
                    maxLines = 5,
                    shape = RoundedCornerShape(20.dp),
                    singleLine = false
                )
                Spacer(modifier = Modifier.width(6.dp))
                Button(
                    onClick = {
                        val message = input.trim()
                        if (message.isNotEmpty()) {
                            vm.submitChat(message)
                            input = ""
                        }
                    },
                    enabled = input.isNotBlank() && !busy,
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(48.dp).padding(bottom = 2.dp)
                ) { Text("↑", style = MaterialTheme.typography.headlineSmall) }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onStartSpeech { spoken -> vm.submitChat(spoken) } }, enabled = !busy) {
                Text("Tap to speak", style = MaterialTheme.typography.labelMedium)
            }
            if (messages.isNotEmpty()) {
                Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { vm.newConversation() }) { Text("New chat", style = MaterialTheme.typography.labelMedium) }
            }
        }
    }
}

@Composable
private fun StatusLine(state: ModelState) {
    val text = when (state) {
        ModelState.Idle -> "No model loaded. Open the Model tab."
        is ModelState.Downloading -> "Downloading ${state.doneMb} of ${state.totalMb} MB"
        is ModelState.Loading -> "Loading the model. This can take 20 seconds."
        is ModelState.Ready -> "Model ready on ${state.backend}."
        is ModelState.Error -> state.message
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (state is ModelState.Error) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (state is ModelState.Downloading) {
        Spacer(modifier = Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun ModelTab(vm: AssistantViewModel, modelState: ModelState) {
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item {
            Text(
                text = "The model runs on this phone. Your text does not leave it.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Use Wi-Fi for the download. A stopped download goes on from the same place. " +
                    "Load one model at a time.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
        items(Llm.OPTIONS) { option ->
            ModelCard(option, modelState, vm)
        }
    }
}

@Composable
private fun ModelCard(option: Llm.Option, state: ModelState, vm: AssistantViewModel) {
    val downloaded = vm.isDownloaded(option)
    val ready = state is ModelState.Ready && state.modelId == option.id
    val downloading = (state as? ModelState.Downloading)?.takeIf { it.id == option.id }
    val loading = (state as? ModelState.Loading)?.id == option.id
    val error = (state as? ModelState.Error)?.takeIf { it.id == option.id }?.message
    val stoppedMb = vm.partMb(option)
    val otherBusy = when (state) {
        is ModelState.Downloading -> state.id != option.id
        is ModelState.Loading -> state.id != option.id
        else -> false
    }

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(option.label, style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            when {
                ready -> Text("Loaded on ${(state as ModelState.Ready).backend}.")
                downloading != null -> {
                    Text("Downloading ${downloading.doneMb} of ${downloading.totalMb} MB")
                    LinearProgressIndicator(
                        progress = { downloading.progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                }
                loading -> Text("Loading. This can take 20 seconds.")
                downloaded -> Text("Downloaded.")
                stoppedMb > 0 -> Text("$stoppedMb MB is on the phone. Tap Continue to finish.")
                else -> Text("Not downloaded.")
            }
            if (error != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!downloaded && downloading == null && !loading) {
                    Button(onClick = { vm.downloadModel(option) }, enabled = !otherBusy) {
                        Text(if (stoppedMb > 0) "Continue" else "Download")
                    }
                }
                if (downloaded && !ready && !loading) {
                    Button(onClick = { vm.loadModel(option) }, enabled = !otherBusy) { Text("Load") }
                }
                if (downloaded && downloading == null && !loading) {
                    OutlinedButton(onClick = { vm.deleteModel(option) }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
private fun ConnectedAppsTab(vm: AssistantViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text("Apps that work with your assistant, in one place.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
        }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Gmail", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(if (settings.gmailReady) "Connected as ${settings.gmailUser}" else "Not connected", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Email actions are available to the assistant when Gmail is configured.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    TextButton(onClick = { vm.selectTab(3) }) { Text("Manage in Settings") }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Music apps", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    val selectedApp = MusicLauncher.APPS.firstOrNull { it.key == settings.musicApp }
                    Text(if (settings.musicApp == "auto") "Automatic app selection" else selectedApp?.label ?: "Built-in player", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val installedCount = MusicLauncher.APPS.count { MusicLauncher.isInstalled(context, it) }
                    Text("$installedCount supported music apps available on this phone", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    TextButton(onClick = { vm.selectTab(3) }) { Text("Manage in Settings") }
                }
            }
        }
        item {
            Text("Dedicated connection controls and more integrations are coming in the next stage.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
}

@Composable
private fun SettingsTab(vm: AssistantViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var user by remember(settings.gmailUser) { mutableStateOf(settings.gmailUser) }
    var password by remember(settings.gmailPassword) { mutableStateOf(settings.gmailPassword) }
    var showPassword by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.refreshHiddenState() }

    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        item { AccentColorCard(settings.accentColor, vm::setAccentColor) }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Gmail", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Read, mark, delete, send and reply to email. Gmail uses the internet. " +
                            "Your notes, chats and the model stay on this phone.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (settings.gmailReady) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Connected as ${settings.gmailUser}.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = user,
                        onValueChange = { user = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Gmail address") },
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("App password (16 letters)") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None
                        else PasswordVisualTransformation()
                    )
                    TextButton(onClick = { showPassword = !showPassword }) {
                        Text(if (showPassword) "Hide the password" else "Show the password")
                    }
                    Text(
                        "To get an app password: Google Account, Security, 2-Step Verification, " +
                            "App passwords. A normal password does not work. " +
                            "The password stays on this phone.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.saveGmail(user, password) },
                            enabled = user.isNotBlank() && password.isNotBlank()
                        ) { Text("Save Gmail") }
                        if (settings.gmailReady) {
                            OutlinedButton(onClick = { vm.testGmail() }) { Text("Test") }
                            OutlinedButton(onClick = {
                                vm.clearGmail()
                                user = ""
                                password = ""
                            }) { Text("Clear") }
                        }
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Music", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        "Where the music plays. Auto takes the first music app on this phone. " +
                            "The built-in player plays songs saved on the phone.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    MusicOptionRow("Auto", false, settings.musicApp == "auto") {
                        vm.setMusicApp("auto")
                    }
                    for (app in MusicLauncher.APPS) {
                        val installed = MusicLauncher.isInstalled(context, app)
                        MusicOptionRow(
                            label = if (installed) app.label else "${app.label} (not on this phone)",
                            dim = !installed,
                            selected = settings.musicApp == app.key
                        ) { vm.setMusicApp(app.key) }
                    }
                }
            }
        }
        item { MemoryCard(vm) }
        item { NotificationsCard(vm) }
        item { HiddenScreenCard(vm) }
    }
}


@Composable
private fun AccentColorCard(selectedKey: String, onSelect: (String) -> Unit) {
    val selected = AccentOptions.firstOrNull { it.key == selectedKey } ?: AccentOptions.first()
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Appearance", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text("Black stays the foundation. Choose a subtle accent for controls and highlights.", style = MaterialTheme.typography.bodySmall)
            Spacer(modifier = Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AccentOptions.forEach { option ->
                    Box(
                        modifier = Modifier.size(36.dp).clip(CircleShape).background(option.color)
                            .then(if (option.key == selectedKey) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                            .clickable { onSelect(option.key) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (option.key == selectedKey) {
                            Text("✓", color = if (option.key == "white" || option.key == "silver") Color.Black else Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text("Selected: ${selected.label}", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun MemoryCard(vm: AssistantViewModel) {
    val count by vm.memoryCount.collectAsStateWithLifecycle()
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("AI-HUB memory", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "$count saved conversation exchanges on this device. This memory belongs to AI-HUB, " +
                    "not to a particular model, so supported text models share it when you switch.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Memory stays in the app's private local storage. Up to 40 recent exchanges are kept; " +
                    "relevant older exchanges are searched and added to the context when useful. " +
                    "Saved Notes remain separate and can be edited or deleted in the Notes tab.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = { vm.clearMemory() },
                enabled = count > 0
            ) { Text("Clear conversation memory") }
        }
    }
}

@Composable
private fun NotificationsCard(vm: AssistantViewModel) {
    val allowed by vm.notificationAccess.collectAsStateWithLifecycle()
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Notifications", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Read your notifications and reply to them from the assistant. " +
                    "Turn on Notification access for Pocket Assistant on the next screen.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                if (allowed) "Allowed." else "Not allowed.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.openNotificationAccess() }) {
                Text("Allow notification access")
            }
        }
    }
}

@Composable
private fun HiddenScreenCard(vm: AssistantViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val status by vm.hiddenStatus.collectAsStateWithLifecycle()
    val pairingPort by vm.pairingPort.collectAsStateWithLifecycle()
    val busy by vm.hiddenBusy.collectAsStateWithLifecycle()
    var code by remember { mutableStateOf("") }
    val supported = HiddenScreenBridge.isSupported()

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text("Hidden screen", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Play music and do app tasks on a hidden screen. The app does not show on your phone screen. " +
                    "It also reads the screen, reads notifications, finds search results, types, sends messages, " +
                    "presses keys, switches Wi-Fi, Bluetooth, Airplane mode, Do Not Disturb and rotation, and takes screenshots. " +
                    "This uses the phone's own ADB through Wireless debugging. " +
                    "Turn Wireless debugging off when you finish.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(status, style = MaterialTheme.typography.bodyMedium)
            if (pairingPort != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "Use the notification, or put this app in split screen with Settings. " +
                        "Type the 6-digit code from the dialog.",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { value -> code = value.filter { it.isDigit() }.take(6) },
                        modifier = Modifier.weight(1f),
                        label = { Text("6-digit code") },
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            vm.sendPairingCode(code)
                            code = ""
                        },
                        enabled = code.length == 6 && !busy
                    ) { Text("Send") }
                }
            }
            if (busy) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.startPairing() }, enabled = supported && !busy) { Text("Pair") }
                OutlinedButton(onClick = { vm.connectHidden() }, enabled = supported && !busy) { Text("Connect") }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.closeHiddenScreen() }, enabled = supported && !busy) {
                    Text("Close hidden screen")
                }
                TextButton(onClick = { vm.forgetHiddenPairing() }, enabled = supported && !busy) {
                    Text("Forget pairing")
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = settings.hiddenScreen,
                    onCheckedChange = { vm.setHiddenScreen(it) },
                    enabled = supported
                )
                Text(
                    "Use the hidden screen for music and app tasks",
                    modifier = Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                "Steps: 1. Turn on Wireless debugging in Developer options and keep Wi-Fi on. " +
                    "2. Tap Pair, then \"Pair device with pairing code\" in Wireless debugging. " +
                    "3. Type the 6-digit code in the notification. " +
                    "4. Tap Connect. Keep Wireless debugging on while you use the hidden screen.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun MusicOptionRow(label: String, dim: Boolean, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
    }
}
