package dev.kilib1k.opencodemobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

class TermuxCommandResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("request_id") ?: return
        val bundle = intent.getBundleExtra("result")
        val result = JSONObject()
            .put("exit_code", bundle?.getInt("exitCode", -1) ?: -1)
            .put("stdout", bundle?.getString("stdout").orEmpty())
            .put("stderr", bundle?.getString("stderr").orEmpty())
            .put("error", bundle?.getString("errmsg").orEmpty())
        context.getSharedPreferences("termux_command_results", Context.MODE_PRIVATE)
            .edit().putString(id, result.toString()).apply()
    }
}
