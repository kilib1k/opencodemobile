package dev.kilib1k.opencodemobile

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Base64
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.UUID
import kotlinx.coroutines.withTimeout

class TermuxBridge(private val context: Context) {
    fun installed(): Boolean = runCatching {
        context.packageManager.getPackageInfo("com.termux", 0)
    }.isSuccess

    private fun commandIntent(command: String, result: PendingIntent? = null): Intent {
        return Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            if (result != null) putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", result)
        }
    }

    private fun checkAccess() {
        check(installed()) { "Установите Termux из F-Droid или официального GitHub." }
        check(context.checkSelfPermission("com.termux.permission.RUN_COMMAND") == PackageManager.PERMISSION_GRANTED) {
            "Разрешите OpenCode Mobile запуск команд в Termux в настройках Android: Приложения → OpenCode Mobile → Разрешения → Дополнительные разрешения."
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
        val pending = PendingIntent.getBroadcast(
            context, id.hashCode(), callback,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_ONE_SHOT
        )
        context.startService(commandIntent(command, pending))
        return withTimeout(15 * 60 * 1000L) {
            while (true) {
                val result = prefs.getString(id, null)
                if (result != null) {
                    prefs.edit().remove(id).apply()
                    val data = JSONObject(result)
                    val exitCode = data.optInt("exit_code", -1)
                    val output = data.optString("stdout") + "\n" + data.optString("stderr")
                    check(exitCode == 0) {
                        "Команда Termux завершилась с кодом $exitCode:\n" + output.takeLast(2500)
                    }
                    return@withTimeout output
                }
                delay(250)
            }
            @Suppress("UNREACHABLE_CODE")
            ""
        }
    }

    suspend fun setup(onProgress: (Float, String) -> Unit) {
        onProgress(0.08f, "Обновление Termux и установка proot-distro")
        runAndWait("""
mkdir -p "${'$'}HOME/.opencodemobile"
find "${'$'}PREFIX/etc/apt" -type f \( -name "*.list" -o -name "*.sources" \) -exec sed -i 's|https://packages.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g; s|https://packages-cf.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g' {} +
pkg update -y && pkg install -y proot-distro nodejs-lts
""")
        onProgress(0.32f, "Проверка Debian-контейнера")
        runAndWait("""
if proot-distro login debian -- true >/dev/null 2>&1; then
  echo "Debian уже установлен — использую существующий контейнер"
else
  proot-distro install debian
fi
""")
        onProgress(0.52f, "Подготовка пакетов внутри Debian")
        runAndWait("""
proot-distro login debian -- bash -lc 'apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y nodejs npm ca-certificates git curl'
""")
        onProgress(0.78f, "Проверка OpenCode CLI")
        runAndWait("""
proot-distro login debian -- bash -lc '
if command -v opencode >/dev/null 2>&1; then
  echo "OpenCode уже установлен: $(opencode --version 2>/dev/null || echo найден)"
elif [ -e /usr/local/bin/opencode ]; then
  echo "Найден существующий /usr/local/bin/opencode; пропускаю повторную установку"
else
  npm install -g opencode-ai
fi
'
""")
        onProgress(1f, "Готово — Debian и OpenCode готовы к запуску")
    }

    fun addCustomProvider(id: String, name: String, endpoint: String, model: String, apiKey: String) {
        val provider = JSONObject()
            .put("name", name)
            .put("npm", "@ai-sdk/openai-compatible")
            .put("options", JSONObject().put("baseURL", endpoint).put("apiKey", apiKey))
            .put("models", JSONObject().put(model, JSONObject().put("name", model)))
        val patch = JSONObject().put("provider", JSONObject().put(id, provider))
        val encoded = Base64.encodeToString(patch.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        run("""
proot-distro login debian -- bash -lc 'mkdir -p ~/.config/opencode; node -e '\''const fs=require("fs"),p=process.env.HOME+"/.config/opencode/opencode.json";let c={};try{c=JSON.parse(fs.readFileSync(p,"utf8"))}catch{};const x=JSON.parse(Buffer.from("$encoded","base64").toString());c.provider={...(c.provider||{}),...x.provider};fs.writeFileSync(p,JSON.stringify(c,null,2))'\'''
""")
    }

    fun startServer() = run("""
proot-distro login debian -- bash -lc 'if ! pgrep -af "[o]pencode serve" >/dev/null; then nohup opencode serve --hostname 127.0.0.1 --port 4096 > "${'$'}HOME/opencode-server.log" 2>&1 </dev/null & fi'
""")
}
