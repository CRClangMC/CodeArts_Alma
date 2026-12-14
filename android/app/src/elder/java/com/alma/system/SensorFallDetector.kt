package com.alma.system

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/**
 * 传感器摔倒检测（spec 5.12-A）。
 *
 * 判定链：自由落体（合加速度 < 0.3g 持续 ≥300ms）→ 冲击（合加速度 > 2.5g）→ 回调疑似摔倒。
 * 阈值依据：0.3g 覆盖失重感、2.5g 覆盖常见跌倒冲击峰值；同类疑似 60s 冷却抑制抖动误报。
 * 仅回调疑似，**不直接呼叫**；10s 可取消倒数与急救由 [FallGuardCoordinator] 承接。
 */
class SensorFallDetector(
    context: Context,
    private val onFallSuspected: (accelPeak: Float, gyroPeak: Float) -> Unit
) : SensorEventListener {

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private var freeFallSince = 0L
    private var gyroPeak = 0f
    private var lastFallAt = 0L

    fun start() {
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        gyroscope?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val magnitude = sqrt(
                event.values[0] * event.values[0] +
                    event.values[1] * event.values[1] +
                    event.values[2] * event.values[2]
            )
            if (magnitude > gyroPeak) gyroPeak = magnitude
            return
        }
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return

        val g = sqrt(
            event.values[0] * event.values[0] +
                event.values[1] * event.values[1] +
                event.values[2] * event.values[2]
        ) / SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()

        if (g < FREE_FALL_G) {
            if (freeFallSince == 0L) freeFallSince = now
            if (now - freeFallSince >= FREE_FALL_MS && g > IMPACT_G) {
                triggerFall(g, now)
            }
            return
        }

        // 自由落体后出现冲击
        if (freeFallSince != 0L && g > IMPACT_G) {
            val duration = now - freeFallSince
            if (duration >= FREE_FALL_MS) triggerFall(g, now)
            freeFallSince = 0L
        } else if (g >= FREE_FALL_G) {
            freeFallSince = 0L
        }
    }

    private fun triggerFall(accelPeak: Float, now: Long) {
        if (now - lastFallAt < COOLDOWN_MS) return
        lastFallAt = now
        val peak = gyroPeak
        gyroPeak = 0f
        onFallSuspected(accelPeak, peak)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        private const val FREE_FALL_G = 0.3f
        private const val IMPACT_G = 2.5f
        private const val FREE_FALL_MS = 300L
        private const val COOLDOWN_MS = 60_000L
    }
}