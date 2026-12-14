package com.alma.system

import android.content.Context
import android.util.Log
import com.alma.data.repository.EventRepository
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * 事件待补发队列（DFX 4.2-4 / spec 5.13.3-2/4）。
 *
 * 上报离线/超时 → 落本地 SharedPreferences JSON 队列（最多 50 条，超限丢弃最旧）；
 * 重连后 [flush] 按序补发，成功一条出队一条，失败保留等待下次。
 * 仅存脱敏字段（类型/来源/时间/冷却），不含手机号与对话原文。
 */
class PendingEventQueue(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun enqueueTrigger(
        triggerType: String,
        source: String,
        detectedAt: String,
        cooldownUntil: String?
    ) {
        val obj = JSONObject()
            .put(FIELD_KIND, KIND_TRIGGER)
            .put("trigger_type", triggerType)
            .put("source", source)
            .put("detected_at", detectedAt)
        if (cooldownUntil != null) obj.put("cooldown_until", cooldownUntil)
        append(obj)
    }

    fun enqueueHeartbeat(lastInteractionAt: String) {
        append(
            JSONObject()
                .put(FIELD_KIND, KIND_HEARTBEAT)
                .put("last_interaction_at", lastInteractionAt)
        )
    }

    fun size(): Int = read().length()

    suspend fun flush(repo: EventRepository) {
        val items = read()
        if (items.length() == 0) return
        val remain = JSONArray()
        var sent = 0
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val ok = try {
                send(repo, obj)
                true
            } catch (e: Exception) {
                Log.w(TAG, "pending event flush failed, keep for retry", e)
                false
            }
            if (ok) sent += 1 else remain.put(obj)
        }
        write(remain)
        if (sent > 0) Log.i(TAG, "pending events flushed: $sent")
    }

    private suspend fun send(repo: EventRepository, obj: JSONObject) {
        when (obj.optString(FIELD_KIND)) {
            KIND_TRIGGER -> repo.reportTrigger(
                triggerType = obj.optString("trigger_type"),
                source = obj.optString("source"),
                detectedAt = obj.optString("detected_at"),
                notifiedFamily = true,
                cooldownUntil = obj.optString("cooldown_until").takeIf { it.isNotBlank() }
            )
            KIND_HEARTBEAT -> repo.reportHeartbeat(
                lastInteractionAt = obj.optString("last_interaction_at"),
                deviceId = null
            )
            else -> Unit
        }
    }

    private fun append(obj: JSONObject) {
        val items = read()
        val kept = JSONArray()
        val start = if (items.length() >= MAX_SIZE) 1 else 0
        for (i in start until items.length()) {
            items.optJSONObject(i)?.let { kept.put(it) }
        }
        kept.put(obj)
        write(kept)
    }

    private fun read(): JSONArray = try {
        JSONArray(prefs.getString(KEY_QUEUE, EMPTY_ARRAY))
    } catch (e: JSONException) {
        Log.w(TAG, "pending queue corrupted, reset", e)
        JSONArray()
    }

    private fun write(items: JSONArray) {
        prefs.edit().putString(KEY_QUEUE, items.toString()).apply()
    }

    companion object {
        private const val TAG = "guard.queue"
        private const val PREFS_NAME = "alma_guard_pending"
        private const val KEY_QUEUE = "queue"
        private const val EMPTY_ARRAY = "[]"
        private const val MAX_SIZE = 50
        private const val FIELD_KIND = "kind"
        private const val KIND_TRIGGER = "trigger"
        private const val KIND_HEARTBEAT = "heartbeat"
    }
}