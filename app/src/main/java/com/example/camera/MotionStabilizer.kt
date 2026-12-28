package com.example.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.view.Display
import android.view.Surface
import kotlin.math.atan2
import kotlin.math.exp

/**
 * Real-time OIS-style electronic motion stabilizer feeding OpenGL ES MVP offsets (lock-free):
 * - Tier 1: Hardware Gyroscope (TYPE_GYROSCOPE) for ultra-precise angular shake cancellation.
 * - Tier 2: Game / Rotation Vector (TYPE_GAME_ROTATION_VECTOR) for virtual-gyro devices.
 * - Tier 3: Hardware Accelerometer (TYPE_ACCELEROMETER) for devices without a physical gyro
 *   (such as Samsung Galaxy F12 SM-F127G), using gravity separation + damped dual-stage
 *   bandpass integration + micro-roll compensation.
 *
 * Uses DisplayManager for exact screen-axis remapping across Portrait and Landscape.
 */
class MotionStabilizer(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val displayManager = context.getSystemService(DisplayManager::class.java)

    private val gyroSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val rotVecSensor: Sensor? =
        if (gyroSensor == null) {
            sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        } else null
    private val accelSensor: Sensor? =
        if (gyroSensor == null && rotVecSensor == null) {
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        } else null

    val modeLabel: String = when {
        gyroSensor != null -> "Gyro EIS"
        rotVecSensor != null -> "Rotation EIS"
        accelSensor != null -> "Motion EIS"
        else -> "Standard EIS"
    }

    val hasMotionSensor: Boolean
        get() = gyroSensor != null || rotVecSensor != null || accelSensor != null

    // Lock-free stabilized NDC offsets consumed directly on the CubeCamGL render thread
    @Volatile var shiftX: Float = 0f
        private set
    @Volatile var shiftY: Float = 0f
        private set
    @Volatile var rollDeg: Float = 0f
        private set

    @Volatile private var cachedDisplayRot: Int = Surface.ROTATION_0
    private var sensorThread: HandlerThread? = null
    private var sensorHandler: Handler? = null

    @Volatile private var active = false
    private var lastTimestampNs = 0L

    // Gyro / rotation vector high-pass displacement state
    private var angleX = 0f
    private var angleY = 0f
    private var angleZ = 0f
    private var hasPrevRot = false
    private var prevRotX = 0f
    private var prevRotY = 0f
    private var prevRotZ = 0f
    private val rotMat = FloatArray(9)
    private val orientAngles = FloatArray(3)

    // Accelerometer complementary gravity + damped spring hand-shake filter state
    private var gravityInit = false
    private var gx = 0f
    private var gy = 0f
    private var gz = 0f
    private var velX = 0f
    private var velY = 0f
    private var posX = 0f
    private var posY = 0f
    private var baseRollInit = false
    private var baseRollRad = 0f

    fun updateDisplayRotationDegrees(degrees: Int) {
        cachedDisplayRot = when (degrees) {
            90 -> Surface.ROTATION_90
            180 -> Surface.ROTATION_180
            270 -> Surface.ROTATION_270
            else -> Surface.ROTATION_0
        }
    }

    fun start() {
        if (active) return
        val sensor = gyroSensor ?: rotVecSensor ?: accelSensor ?: return
        cachedDisplayRot = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation
            ?: cachedDisplayRot
        resetState()
        val thread = sensorThread ?: HandlerThread("CubeCamMotion").also {
            it.start()
            sensorThread = it
            sensorHandler = Handler(it.looper)
        }
        val handler = sensorHandler ?: Handler(thread.looper).also { sensorHandler = it }
        active = true
        // Run sensor callbacks OFF the Main UI Thread for zero UI jitter!
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, handler)
    }

    fun stop() {
        if (!active) return
        active = false
        sensorManager.unregisterListener(this)
        resetState()
    }

    fun release() {
        stop()
        sensorThread?.quitSafely()
        sensorThread = null
        sensorHandler = null
    }

    fun resetState() {
        lastTimestampNs = 0L
        angleX = 0f; angleY = 0f; angleZ = 0f
        hasPrevRot = false
        gravityInit = false
        gx = 0f; gy = 0f; gz = 0f
        velX = 0f; velY = 0f
        posX = 0f; posY = 0f
        baseRollInit = false
        baseRollRad = 0f
        shiftX = 0f
        shiftY = 0f
        rollDeg = 0f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val ts = event.timestamp
        if (lastTimestampNs == 0L) {
            lastTimestampNs = ts
            return
        }
        val dt = ((ts - lastTimestampNs) * 1e-9f).coerceIn(0.002f, 0.05f)
        lastTimestampNs = ts

        val displayRot = cachedDisplayRot

        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> handleGyro(event.values, dt, displayRot)
            Sensor.TYPE_GAME_ROTATION_VECTOR,
            Sensor.TYPE_ROTATION_VECTOR -> handleRotationVector(event.values, dt, displayRot)
            Sensor.TYPE_ACCELEROMETER -> handleAccelerometer(event.values, dt, displayRot)
        }
    }

    private fun handleGyro(v: FloatArray, dt: Float, displayRot: Int) {
        // Remap raw device angular velocity (rad/s) to screen X (right), Y (up), Z (out)
        val wx: Float
        val wy: Float
        val wz = v[2]
        when (displayRot) {
            Surface.ROTATION_90 -> { wx = -v[1]; wy = v[0] }
            Surface.ROTATION_180 -> { wx = -v[0]; wy = -v[1] }
            Surface.ROTATION_270 -> { wx = v[1]; wy = -v[0] }
            else -> { wx = v[0]; wy = v[1] }
        }

        // High-pass leaky integrator: cancels 2-15Hz shake while letting intentional pans glide
        val decay = exp(-dt / GYRO_TAU_SEC)
        angleX = angleX * decay + wx * dt
        angleY = angleY * decay + wy * dt
        angleZ = angleZ * decay + wz * dt

        // Cancel angular shake in camera view space (-Z optical axis):
        // +wy (turn left) moves scene right -> shift quad left (-tx)
        // +wx (tilt up) moves scene down -> shift quad up (+ty)
        // +wz (roll CCW) tilts scene CW -> rotate quad CCW (+rollDeg)
        val tx = (-angleY * GYRO_NDC_GAIN).coerceIn(-MAX_SHIFT_NDC, MAX_SHIFT_NDC)
        val ty = (angleX * GYRO_NDC_GAIN).coerceIn(-MAX_SHIFT_NDC, MAX_SHIFT_NDC)
        val roll = (Math.toDegrees(angleZ.toDouble()).toFloat()).coerceIn(-MAX_ROLL_DEG, MAX_ROLL_DEG)

        shiftX += (tx - shiftX) * SMOOTH_ALPHA
        shiftY += (ty - shiftY) * SMOOTH_ALPHA
        rollDeg += (roll - rollDeg) * SMOOTH_ALPHA
    }

    private fun handleRotationVector(v: FloatArray, dt: Float, displayRot: Int) {
        SensorManager.getRotationMatrixFromVector(rotMat, v)
        SensorManager.getOrientation(rotMat, orientAngles)
        val yaw = orientAngles[0]
        val pitch = orientAngles[1]
        val roll = orientAngles[2]
        if (!hasPrevRot) {
            prevRotX = pitch; prevRotY = yaw; prevRotZ = roll
            hasPrevRot = true
            return
        }
        val dPitch = wrapAngleDiff(pitch - prevRotX)
        val dYaw = wrapAngleDiff(yaw - prevRotY)
        val dRoll = wrapAngleDiff(roll - prevRotZ)
        prevRotX = pitch; prevRotY = yaw; prevRotZ = roll

        val sx: Float
        val sy: Float
        when (displayRot) {
            Surface.ROTATION_90 -> { sx = -dPitch; sy = dYaw }
            Surface.ROTATION_180 -> { sx = -dYaw; sy = -dPitch }
            Surface.ROTATION_270 -> { sx = dPitch; sy = -dYaw }
            else -> { sx = dYaw; sy = dPitch }
        }

        val decay = exp(-dt / GYRO_TAU_SEC)
        angleX = angleX * decay + sy
        angleY = angleY * decay + sx
        angleZ = angleZ * decay + dRoll

        val tx = (-angleY * GYRO_NDC_GAIN).coerceIn(-MAX_SHIFT_NDC, MAX_SHIFT_NDC)
        val ty = (angleX * GYRO_NDC_GAIN).coerceIn(-MAX_SHIFT_NDC, MAX_SHIFT_NDC)
        val rd = (Math.toDegrees(angleZ.toDouble()).toFloat()).coerceIn(-MAX_ROLL_DEG, MAX_ROLL_DEG)

        shiftX += (tx - shiftX) * SMOOTH_ALPHA
        shiftY += (ty - shiftY) * SMOOTH_ALPHA
        rollDeg += (rd - rollDeg) * SMOOTH_ALPHA
    }

    private fun handleAccelerometer(v: FloatArray, dt: Float, displayRot: Int) {
        if (!gravityInit) {
            gx = v[0]; gy = v[1]; gz = v[2]
            gravityInit = true
            return
        }
        // Complementary low-pass separates gravity from instantaneous linear hand-shake
        val gAlpha = exp(-dt / ACCEL_GRAV_TAU_SEC)
        gx = gx * gAlpha + v[0] * (1f - gAlpha)
        gy = gy * gAlpha + v[1] * (1f - gAlpha)
        gz = gz * gAlpha + v[2] * (1f - gAlpha)

        val linX = v[0] - gx
        val linY = v[1] - gy

        // Remap linear acceleration to current screen coordinates
        val sxAcc: Float
        val syAcc: Float
        val gsx: Float
        val gsy: Float
        when (displayRot) {
            Surface.ROTATION_90 -> { sxAcc = -linY; syAcc = linX; gsx = -gy; gsy = gx }
            Surface.ROTATION_180 -> { sxAcc = -linX; syAcc = -linY; gsx = -gx; gsy = -gy }
            Surface.ROTATION_270 -> { sxAcc = linY; syAcc = -linX; gsx = gy; gsy = -gx }
            else -> { sxAcc = linX; syAcc = linY; gsx = gx; gsy = gy }
        }

        // Smooth soft deadband suppresses static sensor noise without stepping during gentle shakes
        val ax = softDeadband(sxAcc, ACCEL_DEADBAND)
        val ay = softDeadband(syAcc, ACCEL_DEADBAND)

        // Damped spring-mass velocity integrator + direct transient impulse mimics a floating OIS lens
        val velDamp = exp(-dt / ACCEL_VEL_TAU_SEC)
        val posDamp = exp(-dt / ACCEL_POS_TAU_SEC)
        velX = velX * velDamp + ax * dt
        velY = velY * velDamp + ay * dt
        posX = (posX * posDamp + velX * dt * ACCEL_POS_GAIN + ax * ACCEL_IMPULSE_GAIN)
            .coerceIn(-MAX_SHIFT_NDC, MAX_SHIFT_NDC)
        posY = (posY * posDamp + velY * dt * ACCEL_POS_GAIN + ay * ACCEL_IMPULSE_GAIN)
            .coerceIn(-MAX_SHIFT_NDC, MAX_SHIFT_NDC)

        // Guard micro-roll compensation when device is tilted flat/overhead so atan2 never explodes
        val targetRollDeg: Float
        if (kotlin.math.abs(gsx) + kotlin.math.abs(gsy) > 2.0f) {
            val curRollRad = atan2(gsx, gsy)
            if (!baseRollInit) {
                baseRollRad = curRollRad
                baseRollInit = true
            } else {
                val rAlpha = exp(-dt / ROLL_TAU_SEC)
                baseRollRad += wrapAngleDiff(curRollRad - baseRollRad) * (1f - rAlpha)
            }
            targetRollDeg = Math.toDegrees(wrapAngleDiff(curRollRad - baseRollRad).toDouble())
                .toFloat()
                .coerceIn(-MAX_ROLL_DEG, MAX_ROLL_DEG)
        } else {
            baseRollInit = false
            targetRollDeg = 0f
        }

        shiftX += (posX - shiftX) * SMOOTH_ALPHA
        shiftY += (posY - shiftY) * SMOOTH_ALPHA
        rollDeg += (targetRollDeg - rollDeg) * 0.45f
    }

    private fun softDeadband(value: Float, threshold: Float): Float {
        return when {
            value > threshold -> value - threshold
            value < -threshold -> value + threshold
            else -> 0f
        }
    }

    private fun wrapAngleDiff(rad: Float): Float {
        var d = rad
        while (d > Math.PI) d -= (2.0 * Math.PI).toFloat()
        while (d < -Math.PI) d += (2.0 * Math.PI).toFloat()
        return d
    }

    companion object {
        const val MAX_SHIFT_NDC = 0.16f
        const val MAX_ROLL_DEG = 3.2f

        private const val GYRO_TAU_SEC = 0.30f
        private const val GYRO_NDC_GAIN = 1.70f
        private const val ACCEL_DEADBAND = 0.06f
        private const val ACCEL_GRAV_TAU_SEC = 0.25f
        private const val ACCEL_VEL_TAU_SEC = 0.16f
        private const val ACCEL_POS_TAU_SEC = 0.30f
        private const val ACCEL_POS_GAIN = 22.0f
        private const val ACCEL_IMPULSE_GAIN = 0.018f
        private const val ROLL_TAU_SEC = 0.45f
        private const val SMOOTH_ALPHA = 0.62f
    }
}
