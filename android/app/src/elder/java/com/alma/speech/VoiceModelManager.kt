package com.alma.speech

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 离线语音模型管理：从 assets 清单读取模型文件，下载到私有目录并做 SHA256 校验。
 *
 * 设计约束（P0）：
 * - 模型不进 APK，仅清单 `assets/voice_models.json` 随包；
 * - 下载到 `filesDir/voices/<dir>/`，边下边算 SHA256，校验通过后原子替换；
 * - [isReady] 用体积快速判定，真正完整性由 [verifyAll] 全量校验；
 * - 不打印文件内容/隐私，仅记录状态日志。
 *
 * DTO 用 `var` + 默认值，保证 Gson 在 JDK17 下能反射填充（避免 Kotlin `val` 的 final 字段限制）。
 */
class VoiceModelManager(private val context: Context) {

    data class VoiceFile(
        var path: String = "",
        var url: String = "",
        var size: Long = 0L,
        var sha256: String = "",
    )

    data class VoiceModel(
        var dir: String = "",
        var files: List<VoiceFile> = emptyList(),
    )

    data class Manifest(
        var version: Int = 0,
        var models: Map<String, VoiceModel> = emptyMap(),
    )

    /** 下载进度：已完成字节 / 总字节。 */
    fun interface ProgressListener {
        fun onProgress(done: Long, total: Long)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun loadManifest(): Manifest =
        context.assets.open(MANIFEST_ASSET).bufferedReader().use { parseManifest(it.readText()) }

    fun modelDir(dir: String): File =
        File(File(context.filesDir, VOICE_DIR), dir).apply { mkdirs() }

    /** 快速就绪判断：所有文件存在且体积一致（不做 SHA256）。 */
    fun isReady(model: VoiceModel): Boolean = model.files.all { f ->
        val file = File(modelDir(model.dir), f.path)
        file.isFile && file.length() == f.size
    }

    /** 全量 SHA256 校验。 */
    suspend fun verifyAll(model: VoiceModel): Boolean = withContext(Dispatchers.IO) {
        model.files.all { f ->
            val file = File(modelDir(model.dir), f.path)
            file.isFile && file.length() == f.size && sha256(file) == f.sha256
        }
    }

    /**
     * 确保模型就绪：**优先从 APK 内置 assets 拷贝**，assets 缺失或校验失败才联网下载。
     * @return 是否全部就绪
     */
    suspend fun ensureModel(model: VoiceModel, listener: ProgressListener? = null): Boolean =
        withContext(Dispatchers.IO) {
            if (ensureFromAssets(model, listener)) return@withContext true
            val total = model.files.sumOf { it.size }
            var done = 0L
            for (f in model.files) {
                val target = File(modelDir(model.dir), f.path)
                if (target.isFile && target.length() == f.size && sha256(target) == f.sha256) {
                    done += f.size
                    listener?.onProgress(done, total)
                    continue
                }
                val ok = downloadOne(f, target) { written ->
                    listener?.onProgress(done + written, total)
                }
                if (!ok) {
                    Log.w(TAG, "下载失败: ${model.dir}/${f.path}")
                    return@withContext false
                }
                done += f.size
                listener?.onProgress(done, total)
            }
            true
        }

    /**
     * 内置模型：把 `assets/voices/<dir>/<path>` 拷到私有目录。
     * 任一待拷文件在 assets 中不存在 → 返回 false，整体回退网络下载（保证旧包/裁剪包仍可用）。
     */
    private fun ensureFromAssets(model: VoiceModel, listener: ProgressListener?): Boolean {
        val total = model.files.sumOf { it.size }
        val pending = model.files.filter { f ->
            val target = File(modelDir(model.dir), f.path)
            !(target.isFile && target.length() == f.size)
        }
        if (pending.isEmpty()) return true
        if (pending.any { !assetExists("$VOICE_DIR/${model.dir}/${it.path}") }) return false
        var done = total - pending.sumOf { it.size }
        for (f in pending) {
            val target = File(modelDir(model.dir), f.path)
            val hex = copyAsset("$VOICE_DIR/${model.dir}/${f.path}", target) ?: return false
            if (!hex.equals(f.sha256, ignoreCase = true)) {
                Log.w(TAG, "assets 校验失败 ${f.path}")
                target.delete()
                return false
            }
            done += f.size
            listener?.onProgress(done, total)
        }
        return true
    }

    private fun assetExists(path: String): Boolean = try {
        context.assets.open(path).use { true }
    } catch (e: Exception) {
        false
    }

    /** 拷贝 assets 文件到私有目录（`.part` 原子替换），返回内容 SHA256；失败返回 null。 */
    private fun copyAsset(assetPath: String, target: File): String? {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.assets.open(assetPath).use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.delete()
                return null
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (e: Exception) {
            Log.w(TAG, "assets 拷贝失败 ${target.name}: ${e.javaClass.simpleName}")
            part.delete()
            null
        }
    }

    private fun downloadOne(f: VoiceFile, target: File, onWritten: (Long) -> Unit): Boolean {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        try {
            val request = Request.Builder().url(f.url).header("User-Agent", UA).build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return false
                val body = resp.body ?: return false
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                part.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            written += n
                            onWritten(written)
                        }
                    }
                }
                if (written != f.size) {
                    Log.w(TAG, "体积不符 ${f.path}: $written != ${f.size}")
                    part.delete()
                    return false
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                if (!actual.equals(f.sha256, ignoreCase = true)) {
                    Log.w(TAG, "SHA256 不符 ${f.path}")
                    part.delete()
                    return false
                }
                if (target.exists()) target.delete()
                return part.renameTo(target)
            }
        } catch (e: Exception) {
            Log.w(TAG, "下载异常 ${f.path}: ${e.javaClass.simpleName}")
            part.delete()
            return false
        }
    }

    companion object {
        private const val TAG = "voice.model"
        private const val MANIFEST_ASSET = "voice_models.json"
        private const val VOICE_DIR = "voices"
        private const val UA = "AlmaAndroid/1.0"
        const val MODEL_ASR = "asr"
        const val MODEL_TTS = "tts"

        fun parseManifest(json: String): Manifest = Gson().fromJson(json, Manifest::class.java)

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}