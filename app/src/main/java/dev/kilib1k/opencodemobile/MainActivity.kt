package dev.kilib1k.opencodemobile

import android.os.Bundle
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { App() } }
}

private enum class Tab(val title: String) { Home("Главная"), Chat("Чат"), Files("Файлы"), Models("Модели") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val context = LocalContext.current
    val bridge = remember { TermuxBridge(context) }
    val api = remember { OpenCodeApi() }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(Tab.Home) }
    var termux by remember { mutableStateOf(bridge.installed()) }
    var server by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var setupProgress by remember { mutableStateOf<Float?>(null) }
    var setupStage by remember { mutableStateOf("") }
    var setupLog by remember { mutableStateOf("") }
    var showSetupLog by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var snackbar by remember { mutableStateOf("") }
    var session by remember { mutableStateOf("") }
    var directory by remember { mutableStateOf("/root") }
    var prompt by remember { mutableStateOf("") }
    var transcript by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("anthropic/claude-sonnet-4-5") }
    var provider by remember { mutableStateOf("anthropic") }
    var key by remember { mutableStateOf("") }
    var fileList by remember { mutableStateOf(listOf<String>()) }
    var openedPath by remember { mutableStateOf("") }
    var openedText by remember { mutableStateOf("") }
    var providerData by remember { mutableStateOf(JSONObject()) }
    val snackState = remember { SnackbarHostState() }

    LaunchedEffect(snackbar) { if (snackbar.isNotBlank()) { snackState.showSnackbar(snackbar); snackbar = "" } }
    LaunchedEffect(showSetupLog) { if (showSetupLog && setupLog.isBlank()) setupLog = runCatching { bridge.readInstallLog() }.getOrDefault("Не удалось прочитать лог Termux.") }
    fun launchTask(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block() } catch (e: Exception) {
                val errorMessages = mutableListOf<String>()
                var cause: Throwable? = e
                while (cause != null) {
                    cause.message?.takeIf { it.isNotBlank() }?.let { errorMessages.add(it) }
                    cause = cause.cause
                }
                val details = errorMessages.distinct().joinToString("\nCaused by: ")
                    .ifBlank { e::class.java.simpleName }
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("OpenCode Mobile error", details))
                snackbar = "Ошибка скопирована в буфер обмена"
            } finally { busy = false }
        }
    }

    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) darkColorScheme(primary = androidx.compose.ui.graphics.Color(0xFFB8C6FF), secondary = androidx.compose.ui.graphics.Color(0xFFBBC7E8), surface = androidx.compose.ui.graphics.Color(0xFF111318))
        else lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF4355A5), secondary = androidx.compose.ui.graphics.Color(0xFF59658C))
    ) {
        Scaffold(
            topBar = { TopAppBar(title = { Column { Text("OpenCode", style = MaterialTheme.typography.titleLarge); Text("MOBILE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) } }, actions = {
                IconButton(onClick = { launchTask { server = api.health(); notice = if (server) "Сервер доступен" else "Сервер не отвечает" } }) { Icon(Icons.Rounded.Refresh, "Проверить") }
            }) },
            bottomBar = { NavigationBar { Tab.entries.forEach { t ->
                NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(when (t) { Tab.Home -> Icons.Rounded.Home; Tab.Chat -> Icons.Rounded.Chat; Tab.Files -> Icons.Rounded.Folder; Tab.Models -> Icons.Rounded.Tune }, null) }, label = { Text(t.title) })
            } } },
            snackbarHost = { SnackbarHost(snackState) }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (tab) {
                    Tab.Home -> HomeScreen(termux, server, busy, notice, setupProgress, setupStage, setupLog, { showSetupLog = true },
                        check = { termux = bridge.installed(); if (!termux) snackbar = "Установите Termux из F-Droid или GitHub" },
                        setup = { launchTask {
                            setupProgress = 0f
                            try {
                                bridge.setup { value, stage, log -> setupProgress = value; setupStage = stage; setupLog = log }
                                notice = "OpenCode готов. Запускаю сервер…"
                                bridge.startServer()
                                for (attempt in 0 until 20) {
                                    delay(600)
                                    server = api.health()
                                    if (server) break
                                }
                                if (server) { tab = Tab.Chat; snackbar = "OpenCode запущен — можно работать" }
                                else snackbar = "OpenCode установлен, но сервер не ответил. Проверь логи."
                            } catch (e: Exception) {
                                notice = "Ошибка настройки: ${e.message}"
                                throw e
                            } finally { setupProgress = null }
                        } },
                        start = { launchTask { bridge.startServer(); delay(1800); server = api.health(); notice = if (server) "OpenCode Server запущен" else "Команда отправлена. Подождите и проверьте снова." } }
                    )
                    Tab.Chat -> ChatScreen(prompt, { prompt = it }, transcript, busy, model,
                        modelClick = { tab = Tab.Models },
                        send = { launchTask {
                            if (!server) { bridge.startServer(); delay(1500); server = api.health() }
                            check(server) { "OpenCode Server не запущен. Сначала установите окружение на главной." }
                            val sent = prompt
                            try {
                                if (session.isBlank()) session = api.newSession(directory, model)
                                transcript += "\n\n❯ $sent\n"
                                prompt = ""
                                transcript += renderParts(api.prompt(session, directory, sent, model)) + "\n"
                            } catch (e: Exception) {
                                val serverLog = bridge.readServerLog()
                                transcript += "\n\n[ОШИБКА] ${e.message}\n\n[ЛОГ OPENCODE SERVER]\n${serverLog.takeLast(7000)}\n"
                                throw IllegalStateException("${e.message}\nЛог сервера добавлен в историю чата.", e)
                            }
                        } },
                        newChat = { session = ""; transcript = "" }
                    )
                    Tab.Files -> FilesScreen(directory, { directory = it }, fileList, openedPath, openedText,
                        load = { path -> launchTask {
                            val response = api.listFiles(path, path)
                            val arr = response.optJSONArray("data") ?: response.optJSONArray("data") ?: response.optJSONArray("items") ?: response.optJSONArray("files") ?: JSONArray()
                            fileList = (0 until arr.length()).mapNotNull { i ->
                                val o = arr.optJSONObject(i)
                                if (o == null) arr.optString(i).takeIf { it.isNotBlank() }
                                else {
                                    val name = o.optString("name").ifBlank { o.optString("path").substringAfterLast("/") }
                                    if (name.isBlank()) null else if (o.optString("type") == "directory" || o.optBoolean("isDirectory")) "$name/" else name
                                }
                            }
                            openedPath = ""; openedText = ""
                        } },
                        open = { name -> if (name.isBlank()) { openedPath = ""; openedText = "" } else if (name.endsWith("/")) {
                            directory = (directory.trimEnd('/') + "/" + name.trimEnd('/'))
                            launchTask {
                                val response = api.listFiles(directory, directory)
                                val arr = response.optJSONArray("data") ?: response.optJSONArray("items") ?: response.optJSONArray("files") ?: JSONArray()
                                fileList = (0 until arr.length()).mapNotNull { i ->
                                    val o = arr.optJSONObject(i)
                                    if (o == null) arr.optString(i).takeIf { it.isNotBlank() } else {
                                        val n = o.optString("name").ifBlank { o.optString("path").substringAfterLast("/") }
                                        if (n.isBlank()) null else if (o.optString("type") == "directory" || o.optBoolean("isDirectory")) "$n/" else n
                                    }
                                }
                            }
                        } else launchTask {
                            val path = if (directory.endsWith("/")) directory + name else "$directory/$name"
                            openedPath = path; openedText = api.readFile(directory, path)
                        } }
                    )
                    Tab.Models -> ModelsScreen(provider, { provider = it }, key, { key = it }, model, { model = it }, providerData, bridge,
                        refresh = { launchTask { providerData = api.providers(); snackbar = "Список провайдеров обновлён" } },
                        connect = { launchTask { api.connect(provider, key); key = ""; snackbar = "API-ключ сохранён в OpenCode" } }
                    )
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                if (showSetupLog) {
                    AlertDialog(onDismissRequest = { showSetupLog = false }, title = { Text("Логи установки") }, text = { Text(setupLog.ifBlank { "Лог пока пуст. Начни установку окружения." }, Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }, confirmButton = { TextButton(onClick = { showSetupLog = false }) { Text("Закрыть") } })
                }
            }
        }
    }
}

@Composable
private fun HomeScreen(termux: Boolean, server: Boolean, busy: Boolean, status: String, setupProgress: Float?, setupStage: String, setupLog: String, showLog: () -> Unit, check: () -> Unit, setup: () -> Unit, start: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(Modifier.padding(22.dp)) {
                Text("Твой AI-разработчик", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text("OpenCode работает локально в Debian через Termux. Подключай свои модели и работай с проектами прямо с телефона.")
                Spacer(Modifier.height(18.dp))
                FilledTonalButton(onClick = start, enabled = termux && !busy) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Запустить OpenCode") }
            }
        }
        Text("Состояние", style = MaterialTheme.typography.titleLarge)
        StatusItem("Termux", if (termux) "Установлен" else "Не найден", termux)
        StatusItem("OpenCode Server", if (server) "Работает" else "Не запущен", server)
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Первоначальная настройка", style = MaterialTheme.typography.titleLarge)
                Text("1. Установи Termux из F-Droid или GitHub. Открой его хотя бы один раз и разреши запуск команд внешними приложениями.")
                OutlinedButton(onClick = check) { Text("Проверить Termux") }
                HorizontalDivider()
                Text("2. Установи Linux-окружение", style = MaterialTheme.typography.titleMedium)
                Text("Приложение проверит существующий Debian и OpenCode, установит только недостающие компоненты и покажет ход каждого этапа.")
                Button(onClick = setup, enabled = termux && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (setupProgress != null) "Настройка…" else "Установить окружение") }
                if (setupProgress != null) {
                    LinearProgressIndicator(progress = { setupProgress }, modifier = Modifier.fillMaxWidth())
                    Text(setupStage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${(setupProgress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(onClick = showLog, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Terminal, null); Spacer(Modifier.width(8.dp)); Text("Логи установки") }
            }
        }
        Text("Зеркало репозиториев Termux можно выбрать через termux-change-repo в самом Termux перед установкой.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StatusItem(title: String, value: String, good: Boolean) {
    ListItem(headlineContent = { Text(title) }, supportingContent = { Text(value) }, leadingContent = {
        Icon(if (good) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
    })
}

@Composable
private fun ChatScreen(prompt: String, onPrompt: (String) -> Unit, transcript: String, busy: Boolean, model: String, modelClick: () -> Unit, send: () -> Unit, newChat: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Рабочая сессия", style = MaterialTheme.typography.titleLarge); Text(model, style = MaterialTheme.typography.bodySmall) }
            IconButton(onClick = modelClick) { Icon(Icons.Rounded.Tune, "Модель") }
            IconButton(onClick = newChat) { Icon(Icons.Rounded.Add, "Новый чат") }
        }
        Spacer(Modifier.height(10.dp))
        Card(Modifier.weight(1f).fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            if (transcript.isBlank()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Code, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp)); Text("С чего начнём?", style = MaterialTheme.typography.titleLarge)
                    Text("Опиши задачу для OpenCode.")
                }
            } else Text(transcript, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(prompt, onPrompt, Modifier.fillMaxWidth(), placeholder = { Text("Напиши промпт…") }, minLines = 2, maxLines = 5, shape = RoundedCornerShape(20.dp))
        Spacer(Modifier.height(8.dp))
        Button(onClick = send, enabled = prompt.isNotBlank() && !busy, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Send, null); Spacer(Modifier.width(8.dp)); Text("Отправить") }
    }
}

@Composable
private fun FilesScreen(directory: String, setDirectory: (String) -> Unit, files: List<String>, openedPath: String, content: String, load: (String) -> Unit, open: (String) -> Unit) {
    val context = LocalContext.current
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) runCatching { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) } }
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("Файлы проекта", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(directory, setDirectory, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Путь в Debian") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { load(directory) }) { Icon(Icons.Rounded.FolderOpen, null); Text("Открыть") }
            OutlinedButton(onClick = {
                val parent = directory.trimEnd('/').substringBeforeLast('/', "").ifBlank { "/" }
                setDirectory(parent); load(parent)
            }, enabled = directory != "/") { Icon(Icons.Rounded.ArrowUpward, null); Text("Вверх") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("/root", "/workspace", "/tmp").forEach { path ->
                AssistChip(onClick = { setDirectory(path); load(path) }, label = { Text(path) }, leadingIcon = { Icon(Icons.Rounded.Folder, null) })
            }
        }
        if (openedPath.isNotBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(openedPath.substringAfterLast("/"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(onClick = { saveLauncher.launch(openedPath.substringAfterLast("/")) }) { Icon(Icons.Rounded.Download, "Скачать") }
                IconButton(onClick = { open("") }) { Icon(Icons.Rounded.Close, "Закрыть") }
            }
            Text(content, Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(8.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        } else {
            LazyColumn(Modifier.weight(1f)) {
                items(files) { name -> ListItem(headlineContent = { Text(name) }, leadingContent = { Icon(if (name.endsWith("/")) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile, null) }, modifier = Modifier.fillMaxWidth().clickable { open(name) })
                }
            }
            Text("Содержимое каталога будет показано после загрузки.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelsScreen(provider: String, setProvider: (String) -> Unit, key: String, setKey: (String) -> Unit, model: String, setModel: (String) -> Unit,
                         data: JSONObject, bridge: TermuxBridge, refresh: () -> Unit, connect: () -> Unit) {
    var customId by remember { mutableStateOf("my-provider") }
    var customName by remember { mutableStateOf("My Provider") }
    var endpoint by remember { mutableStateOf("https://api.example.com/v1") }
    var customModel by remember { mutableStateOf("model-id") }
    var customKey by remember { mutableStateOf("") }
    val providers = listOf("anthropic" to "Claude", "openai" to "OpenAI / ChatGPT", "google" to "Google Gemini", "openrouter" to "OpenRouter", "deepseek" to "DeepSeek", "xai" to "xAI", "groq" to "Groq", "opencode" to "OpenCode Zen / Console")
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Провайдеры и модели", style = MaterialTheme.typography.headlineSmall)
        Text("Добавь API-ключ и укажи модель в формате provider/model.")
        ExposedDropdownMenuBox(expanded, { expanded = it }) {
            OutlinedTextField(providers.find { it.first == provider }?.second ?: provider, {}, Modifier.menuAnchor().fillMaxWidth(), readOnly = true, label = { Text("Провайдер") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) })
            ExposedDropdownMenu(expanded, { expanded = false }) {
                providers.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { setProvider(id); expanded = false }) }
            }
        }
        OutlinedTextField(key, setKey, Modifier.fillMaxWidth(), label = { Text("API-ключ") }, singleLine = true)
        Button(onClick = connect, enabled = key.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Подключить провайдера") }
        if (provider == "opencode") {
            Text("Бесплатные модели OpenCode", style = MaterialTheme.typography.titleLarge)
            Text("Войди в OpenCode Console, создай API key и подключи его выше. Бесплатные модели могут иметь дневные лимиты и меняться.")
            val freeModels = listOf(
                "Big Pickle" to "big-pickle",
                "DeepSeek V4.1 Flash Free" to "deepseek-v4.1-flash-free",
                "MiMo-V2.6 Flash Free" to "mimo-v2.6-flash-free",
                "Nemotron 3.5 Lightning Free" to "nemotron-3.5-lightning-free",
                "Nemotron 3.5 Super VL Free" to "nemotron-3.5-super-vl-free",
                "Muse Ember 1.1 Free" to "muse-ember-1.1-free",
                "Tidepool Alpha Free" to "tidepool-alpha-free",
                "Seaglass Alpha Free" to "seaglass-alpha-free",
                "Iceman Free" to "iceman-free",
                "Flint 40B Free" to "flint-40b-free",
                "Hy4 Flash Free" to "hy4-flash-free",
                "SubQ Savant 1.4 Free" to "subq-savant-1.4-free"
            )
            freeModels.forEach { (title, id) ->
                OutlinedButton(onClick = { setModel("opencode/$id") }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (model == "opencode/$id") "✓ $title" else title)
                }
            }
        }
        HorizontalDivider()
        Text("Активная модель", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(model, setModel, Modifier.fillMaxWidth(), label = { Text("provider/model") }, placeholder = { Text("anthropic/claude-sonnet-4-5") })
        OutlinedButton(onClick = refresh, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Refresh, null); Text("Обновить провайдеров") }
        HorizontalDivider()
        Text("Свой OpenAI-compatible API", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(customId, { customId = it }, Modifier.fillMaxWidth(), label = { Text("ID провайдера") }, singleLine = true)
        OutlinedTextField(customName, { customName = it }, Modifier.fillMaxWidth(), label = { Text("Название") }, singleLine = true)
        OutlinedTextField(endpoint, { endpoint = it }, Modifier.fillMaxWidth(), label = { Text("Base URL") }, singleLine = true)
        OutlinedTextField(customModel, { customModel = it }, Modifier.fillMaxWidth(), label = { Text("ID модели") }, singleLine = true)
        OutlinedTextField(customKey, { customKey = it }, Modifier.fillMaxWidth(), label = { Text("API-ключ") }, singleLine = true)
        OutlinedButton(onClick = {
            bridge.addCustomProvider(customId.trim(), customName.trim(), endpoint.trim(), customModel.trim(), customKey)
            setModel("${customId.trim()}/${customModel.trim()}")
            customKey = ""
        }, enabled = customId.isNotBlank() && customName.isNotBlank() && endpoint.startsWith("http") && customModel.isNotBlank() && customKey.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Добавить провайдера")
        }
        Text("Пользовательский endpoint сохраняется в ~/.config/opencode/opencode.json внутри Debian. API-ключ хранится в конфигурации OpenCode.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun renderParts(raw: String): String = runCatching {
    val root = JSONObject(raw)
    val items = root.optJSONArray("data") ?: root.optJSONArray("items") ?: root.optJSONArray("messages")
    val message = (if (items != null) {
        (0 until items.length()).asSequence()
            .mapNotNull { items.optJSONObject(it) }
            .firstOrNull { it.optString("type") == "assistant" }
    } else null) ?: root
    val parts = message.optJSONArray("content") ?: message.optJSONArray("parts") ?: JSONArray()
    buildString {
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            when (part.optString("type")) {
                "text" -> append(part.optString("text")).append("\n")
                "reasoning" -> append("[REASONING] ").append(part.optString("text")).append("\n")
                "tool" -> {
                    val state = part.optJSONObject("state")
                    append("\n[TOOL CALL] ").append(part.optString("name", part.optString("tool")))
                        .append(" · ").append(state?.optString("status") ?: "running").append("\n")
                    if (state != null) {
                        append("Input: ").append(state.opt("input")?.toString().orEmpty()).append("\n")
                        val output = state.optJSONArray("content")
                        if (output != null) {
                            for (j in 0 until output.length()) append(output.optJSONObject(j)?.optString("text") ?: output.opt(j).toString()).append("\n")
                        }
                        state.optString("error").takeIf { it.isNotBlank() }?.let { append("Error: ").append(it).append("\n") }
                    }
                }
                else -> append(part.toString()).append("\n")
            }
        }
    }.ifBlank { message.toString() }
}.getOrDefault(raw)
