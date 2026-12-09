package dev.kilib1k.opencodemobile

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Base64
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.UUID

class TermuxBridge(private val context: Context) {
    fun installed(): Boolean = runCatching { context.packageManager.getPackageInfo("com.termux", 0) }.isSuccess

    private fun commandIntent(command: String, result: PendingIntent? = null): Intent =
        Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            if (result != null) putExtra("pendingIntent", result)
        }

    private fun checkAccess() {
        check(installed()) { "Установите Termux из F-Droid или официального GitHub." }
        check(context.checkSelfPermission("com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED) {
            "Разрешите OpenCode Mobile запуск команд в Termux в настройках Android."
        }
    }

    fun run(command: String) {
        checkAccess()
        context.startService(commandIntent(command))
    }

    private suspend fun runAndWait(command: String): String {
        checkAccess()
        val id = UUID.randomUUID().toString()
        val prefs = context.getSharedPreferences("termux_command_results", Context.MODE_PRIVATE)
        prefs.edit().remove(id).apply()
        val callback = Intent(context, TermuxCommandResultReceiver::class.java).putExtra("request_id", id)
        val pending = PendingIntent.getBroadcast(context, id.hashCode(), callback,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT)
        context.startService(commandIntent(command, pending))
        return withTimeout(15 *  60 * 1000L) {
            while (true) {
                val result = prefs.getString(id, null)
                if (result != null) {
                    prefs.edit().remove(id).apply()
                    val data = JSONObject(result)
                    val output = data.optString("stdout") + "\n" + data.optString("stderr")
                    check(data.optInt("exit_code", -1) == 0) {
                        "Команда Termux завершилась с ошибкой:\n" + output.takeLast(2500)
                    }
                    return@withTimeout output
                }
                delay(200)
            }
            @Suppress("UNREACHABLE_CODE") ""
        }
    }

    private suspend fun runLogged(command: String, stage: String, progress: Float, onProgress: (Float, String, String) -> Unit) {
        val id = UUID.randomUUID().toString().replace("-", "")
        val home = "/data/data/com.termux/files/home"
        val log = "$home/.opencodemobile/install.log"
        val status = "$home/.opencodemobile/$id.exit"
        val payload = "set +e\n$command\nrc=\$?\necho \$rc > '$status'\nexit \$rc\n"
        val encoded = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val launch = "mkdir -p \"$home/.opencodemobile\"; rm -f \"$status\"; nohup bash -c \"echo '$encoded' | base64 -d | bash\" >> \"$log\" 2>&1 </dev/null & echo started"
        run(launch)
        var lastLog = ""
        withTimeout(15 * 60 * 1000L) {
            while (true) {
                val snapshot = runAndWait("if [ -f \"$status\" ]; then printf '__STATE=EXIT:'; cat \"$status\"; else echo '__STATE=RUNNING'; fi; echo __LOG__; tail -n 180 \"$log\" 2>/dev/null")
                val state = snapshot.substringBefore("__LOG__").trim()
                val exitMarker = state.substringAfter("__STATE=EXIT:", "").takeIf { state.startsWith("__STATE=EXIT:") }?.trim()
                val visibleLog = snapshot.substringAfter("__LOG__\n", "")
                if (visibleLog != lastLog) {
                    lastLog = visibleLog
                    onProgress(progress, stage, visibleLog.takeLast(18000))
                }
                if (exitMarker != null) {
                    val code = exitMarker.toIntOrNull() ?: -1
                    check(code == 0) { "$stage завершился с кодом $code:\n${lastLog.takeLast(2500)}" }
                    return@withTimeout
                }
                delay(900)
            }
        }
    }

    suspend fun setup(onProgress: (Float, String, String) -> Unit) {
        onProgress(0.02f, "Подготовка Termux", "")
        runLogged("""
find "${'/etc/apt" -type f \( -name "*.list" -o -name "*.sources" \) -exec sed -i 's|https://packages.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g; s|https://packages-cf.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g' {} +
pkg update -y && pkg install -y proot-distro nodejs-lts
""", "Обновление Termux и установка proot-distro", 0.18f, onProgress)
        runLogged("""
if proot-distro login debian -- true >/dev/null 2>&1; then
  echo "Debian уже установлен — использую существующий контейнер"
else
  proot-distro install debian
fi
""", "Проверка Debian-контейнера", 0.36f, onProgress)
        runLogged("""
proot-distro login debian -- bash -lc 'apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y nodejs npm ca-certificates git curl && mkdir -p /workspace /root/projects'
""", "Подготовка пакетов Debian", 0.62f, onProgress)
        runLogged("""
proot-distro login debian -- bash -lc '
if command -v opencode >/dev/null 2>&1; then
  echo "OpenCode уже установлен: $(opencode --version 2>/dev/null || echo найден)"
elif [ -x /usr/local/bin/opencode ]; then
  echo "Найден существующий /usr/local/bin/opencode"
else
  npm install -g opencode-ai
fi
opencode --version
'
""", "Проверка OpenCode CLI", 0.88f, onProgress)
        onProgress(1f, "OpenCode установлен и готов", "")
    }

    suspend fun readInstallLog(): String = runAndWait("tail -n 300 /data/data/com.termux/files/home/.opencodemobile/install.log 2>/dev/null || true")

    fun addCustomProvider(id: String, name: String, endpoint: String, model: String, apiKey: String) {
        val provider = JSONObject().put("name", name).put("npm", "@ai-sdk/openai-compatible")
            .put("options", JSONObject().put("baseURL", endpoint).put("apiKey", apiKey))
            .put("models", JSONObject().put(model, JSONObject().put("name", model)))
        val patch = JSONObject().put("provider", JSONObject().put(id, provider))
        val encoded = Base64.encodeToString(patch.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        run("""
proot-distro login debian -- bash -lc 'mkdir -p ~/.config/opencode; node -e '\''const fs=require("fs"),p=process.env.HOME+"/.config/opencode/opencode.json";let c={};try{c=JSON.parse(fs.readFileSync(p,"utf8"))}catch{};const x=JSON.parse(Buffer.from("$encoded","base64").toString());c.provider={...(c.provider||{}),...x.provider};fs.writeFileSync(p,JSON.stringify(c,null,2))'\'''
""")
    }

    fun startServer() = run("""
proot-distro login debian -- bash -lc 'if ! pgrep -af "[o]pencode serve" >/dev/null; then nohup opencode serve --hostname 127.0.0.1 --port 4096 > "${'/opencode-server.log" 2>&1 </dev/null & fi'
""")
}
}PREFIX/etc/apt" -type f \( -name "*.list" -o -name "*.sources" \) -exec sed -i 's|https://packages.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g; s|https://packages-cf.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g' {} +
pkg update -y && pkg install -y proot-distro nodejs-lts
""", "Обновление Termux и установка proot-distro", 0.18f, onProgress)
        runLogged("""
if proot-distro login debian -- true >/dev/null 2>&1; then
  echo "Debian уже установлен — использую существующий контейнер"
else
  proot-distro install debian
fi
""", "Проверка Debian-контейнера", 0.36f, onProgress)
        runLogged("""
proot-distro login debian -- bash -lc 'apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y nodejs npm ca-certificates git curl && mkdir -p /workspace /root/projects'
""", "Подготовка пакетов Debian", 0.62f, onProgress)
        runLogged("""
proot-distro login debian -- bash -lc '
if command -v opencode >/dev/null 2>&1; then
  echo "OpenCode уже установлен: $(opencode --version 2>/dev/null || echo найден)"
elif [ -x /usr/local/bin/opencode ]; then
  echo "Найден существующий /usr/local/bin/opencode"
else
  npm install -g opencode-ai
fi
opencode --version
'
""", "Проверка OpenCode CLI", 0.88f, onProgress)
        onProgress(1f, "OpenCode установлен и готов", "")
    }

    suspend fun readInstallLog(): String = runAndWait("tail -n 300 /data/data/com.termux/files/home/.opencodemobile/install.log 2>/dev/null || true")

    fun addCustomProvider(id: String, name: String, endpoint: String, model: String, apiKey: String) {
        val provider = JSONObject().put("name", name).put("npm", "@ai-sdk/openai-compatible")
            .put("options", JSONObject().put("baseURL", endpoint).put("apiKey", apiKey))
            .put("models", JSONObject().put(model, JSONObject().put("name", model)))
        val patch = JSONObject().put("provider", JSONObject().put(id, provider))
        val encoded = Base64.encodeToString(patch.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        run("""
proot-distro login debian -- bash -lc 'mkdir -p ~/.config/opencode; node -e '\''const fs=require("fs"),p=process.env.HOME+"/.config/opencode/opencode.json";let c={};try{c=JSON.parse(fs.readFileSync(p,"utf8"))}catch{};const x=JSON.parse(Buffer.from("$encoded","base64").toString());c.provider={...(c.provider||{}),...x.provider};fs.writeFileSync(p,JSON.stringify(c,null,2))'\'''
""")
    }

    fun startServer() = run("""
proot-distro login debian -- bash -lc 'if ! pgrep -af "[o]pencode serve" >/dev/null; then nohup opencode serve --hostname 127.0.0.1 --port 4096 > "\$HOME/opencode-server.log" 2>&1 </dev/null & fi'
""")
}
}HOME/opencode-server.log" 2>&1 </dev/null & fi'
""")
}
}PREFIX/etc/apt" -type f \( -name "*.list" -o -name "*.sources" \) -exec sed -i 's|https://packages.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g; s|https://packages-cf.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g' {} +
pkg update -y && pkg install -y proot-distro nodejs-lts
""", "Обновление Termux и установка proot-distro", 0.18f, onProgress)
        runLogged("""
if proot-distro login debian -- true >/dev/null 2>&1; then
  echo "Debian уже установлен — использую существующий контейнер"
else
  proot-distro install debian
fi
""", "Проверка Debian-контейнера", 0.36f, onProgress)
        runLogged("""
proot-distro login debian -- bash -lc 'apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y nodejs npm ca-certificates git curl && mkdir -p /workspace /root/projects'
""", "Подготовка пакетов Debian", 0.62f, onProgress)
        runLogged("""
proot-distro login debian -- bash -lc '
if command -v opencode >/dev/null 2>&1; then
  echo "OpenCode уже установлен: $(opencode --version 2>/dev/null || echo найден)"
elif [ -x /usr/local/bin/opencode ]; then
  echo "Найден существующий /usr/local/bin/opencode"
else
  npm install -g opencode-ai
fi
opencode --version
'
""", "Проверка OpenCode CLI", 0.88f, onProgress)
        onProgress(1f, "OpenCode установлен и готов", "")
    }

    suspend fun readInstallLog(): String = runAndWait("tail -n 300 /data/data/com.termux/files/home/.opencodemobile/install.log 2>/dev/null || true")

    fun addCustomProvider(id: String, name: String, endpoint: String, model: String, apiKey: String) {
        val provider = JSONObject().put("name", name).put("npm", "@ai-sdk/openai-compatible")
            .put("options", JSONObject().put("baseURL", endpoint).put("apiKey", apiKey))
            .put("models", JSONObject().put(model, JSONObject().put("name", model)))
        val patch = JSONObject().put("provider", JSONObject().put(id, provider))
        val encoded = Base64.encodeToString(patch.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        run("""
proot-distro login debian -- bash -lc 'mkdir -p ~/.config/opencode; node -e '\''const fs=require("fs"),p=process.env.HOME+"/.config/opencode/opencode.json";let c={};try{c=JSON.parse(fs.readFileSync(p,"utf8"))}catch{};const x=JSON.parse(Buffer.from("$encoded","base64").toString());c.provider={...(c.provider||{}),...x.provider};fs.writeFileSync(p,JSON.stringify(c,null,2))'\'''
""")
    }

    fun startServer() = run("""
proot-distro login debian -- bash -lc 'if ! pgrep -af "[o]pencode serve" >/dev/null; then nohup opencode serve --hostname 127.0.0.1 --port 4096 > "${'/opencode-server.log" 2>&1 </dev/null & fi'
""")
}
}HOME/opencode-server.log" 2>&1 </dev/null & fi'
""")
}
