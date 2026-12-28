package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.CameraScreen
import com.example.ui.CameraViewModel
import com.example.ui.PermissionGateScreen
import com.example.ui.theme.CubeCamTheme

class MainActivity : ComponentActivity() {

    private val viewModel: CameraViewModel by viewModels()
    private var orientationListener: OrientationEventListener? = null
    private var displayManager: DisplayManager? = null
    private var lastIconRot: Float = Float.NaN
    private var lastTiltDeg: Int = 999

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        displayManager = getSystemService(DisplayManager::class.java)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        updateDisplayRotation()
        setupOrientationListener()

        setContent {
            CubeCamTheme {
                var cameraGranted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(
                            this, Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                    )
                }
                var audioGranted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(
                            this, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    )
                }

                val permissionsLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { results ->
                    cameraGranted = results[Manifest.permission.CAMERA] == true ||
                        ContextCompat.checkSelfPermission(
                            this, Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                    audioGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
                        ContextCompat.checkSelfPermission(
                            this, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    viewModel.onPermissionsUpdated(cameraGranted, audioGranted)
                }

                val audioOnlyLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    audioGranted = granted
                    viewModel.onPermissionsUpdated(cameraGranted, audioGranted)
                }

                LaunchedEffect(cameraGranted, audioGranted) {
                    viewModel.onPermissionsUpdated(cameraGranted, audioGranted)
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                updateDisplayRotation()
                                orientationListener?.enable()
                                viewModel.onAppResumed()
                            }
                            Lifecycle.Event.ON_PAUSE -> {
                                orientationListener?.disable()
                                viewModel.onAppPaused()
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        orientationListener?.disable()
                    }
                }

                if (cameraGranted) {
                    CameraScreen(
                        viewModel = viewModel,
                        hasAudioPermission = audioGranted,
                        onRequestAudioPermission = {
                            audioOnlyLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    )
                } else {
                    PermissionGateScreen(
                        onRequestPermission = {
                            permissionsLauncher.launch(
                                arrayOf(
                                    Manifest.permission.CAMERA,
                                    Manifest.permission.RECORD_AUDIO
                                )
                            )
                        }
                    )
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateDisplayRotation()
    }

    /** Physical Volume Up/Down shutter button support. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event?.repeatCount == 0) {
                val hasCam = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (hasCam) {
                    viewModel.onVolumeShutterPressed()
                    return true
                }
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun updateDisplayRotation() {
        val rot = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val deg = when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        viewModel.onDisplayRotationChanged(deg)
    }

    private fun setupOrientationListener() {
        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return

                // Compute smooth throttled horizon roll tilt relative to nearest 90° cardinal axis
                val rawMod = orientation % 90
                val tilt = if (rawMod <= 45) -rawMod else (90 - rawMod)
                if (kotlin.math.abs(tilt - lastTiltDeg) >= 1) {
                    lastTiltDeg = tilt
                    viewModel.onHorizonTiltChanged(tilt.toFloat())
                }

                val snapped = when (orientation) {
                    in 65..115 -> 90
                    in 155..205 -> 180
                    in 245..295 -> 270
                    in 335..359, in 0..25 -> 0
                    else -> return // hysteresis deadzone prevents rapid jitter at 45° corners
                }
                val dispRot = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
                val dispDeg = when (dispRot) {
                    Surface.ROTATION_90 -> 90
                    Surface.ROTATION_180 -> 180
                    Surface.ROTATION_270 -> 270
                    else -> 0
                }
                val relative = (dispDeg - snapped + 360) % 360
                val iconRot = when (relative) {
                    90 -> 90f
                    270 -> -90f
                    180 -> 180f
                    else -> 0f
                }
                if (iconRot != lastIconRot) {
                    lastIconRot = iconRot
                    viewModel.onSensorRotationChanged(iconRot)
                }
            }
        }
    }
}
