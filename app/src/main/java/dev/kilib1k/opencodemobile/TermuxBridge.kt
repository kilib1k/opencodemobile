package dev.kilib1k.opencodemobile

import android.content.Context
import android.content.Intent
import android.util.Base64
import org.json.JSONObject

class TermuxBridge(private val context: Context) {
    fun installed(): Boolean = runCatching {
        context.packageManager.getPackageInfo("com.termux", 0)
    }.isSuccess

    fun run(command: String) {
        check(installed()) { "Установите Termux из F-Droid или официального GitHub." }
        check(context.checkSelfPermission("com.termux.permission.RUN_COMMAND") == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            "Разрешите OpenCode Mobile запуск команд в Termux в настройках Termux."
        }
        val intent = Intent("com.termux.RUN_COMMAND").apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startService(intent)
    }

    fun setup() = run("""
mkdir -p "${'$'}HOME/.opencodemobile"
(
  find "${'$'}PREFIX/etc/apt" -type f \( -name "*.list" -o -name "*.sources" \) -exec sed -i 's|https://packages.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g; s|https://packages-cf.termux.dev/apt/termux-main|https://mirror.surf/termux/termux-main|g' {} +
  pkg update -y &&
  pkg install -y proot-distro nodejs-lts &&
  if proot-distro login debian -- true >/dev/null 2>&1; then
    echo "Debian container already exists; using it."
  else
    proot-distro install debian
  fi &&
  proot-distro login debian -- bash -lc 'apt-get update && apt-get install -y nodejs npm ca-certificates git curl && npm install -g opencode-ai' &&
  echo READY
) > "${'$'}HOME/.opencodemobile/install.log" 2>&1
""")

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
