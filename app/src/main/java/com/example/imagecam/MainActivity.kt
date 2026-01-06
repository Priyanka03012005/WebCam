package com.example.imagecam

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.imagecam.ui.theme.ImagecamTheme
import okhttp3.*
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    // Networking Variables
    private val client = OkHttpClient()
    private var webSocket: WebSocket? = null // Correct OkHttp type
    private var isStreaming = mutableStateOf(false)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!hasRequiredPermissions()) {
            ActivityCompat.requestPermissions(this, CAMERAX_PERMISSIONS, 0)
        }
        setContent {
            ImagecamTheme {
                val scaffoldState = rememberBottomSheetScaffoldState()
                val controller = remember {
                    LifecycleCameraController(applicationContext).apply {
                        // FIX: Must enable IMAGE_ANALYSIS for the analyzer to work
                        setEnabledUseCases(
                            CameraController.IMAGE_CAPTURE or
                                    CameraController.VIDEO_CAPTURE or
                                    CameraController.IMAGE_ANALYSIS
                        )

                        setImageAnalysisAnalyzer(analysisExecutor) { imageProxy ->
                            if (isStreaming.value) {
                                processFrameForStreaming(imageProxy)
                            } else {
                                imageProxy.close()
                            }
                        }
                    }
                }

                BottomSheetScaffold(
                    scaffoldState = scaffoldState,
                    sheetPeekHeight = 0.dp,
                    sheetContent = {}
                ) { padding ->
                    Box(modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)) {
                        CameraPreview(
                            controller = controller,
                            modifier = Modifier.fillMaxSize()
                        )

                        Button(
                            onClick = {
                                if (isStreaming.value) stopStreaming() else startStreaming()
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isStreaming.value) Color.Red else Color.Green
                            )
                        ) {
                            Text(if (isStreaming.value) "STOP STREAM" else "START STREAM")
                        }
                    }
                }
            }
        }
    }

    private fun startStreaming() {
        // 1. Double check this IP! Your PC and Phone must be on the same network.
        // Or use a public URL if testing on mobile data.
        val serverUrl = "ws://192.168.0.100:8080"

        val request = Request.Builder()
            .url(serverUrl)
            .build()

        Log.d("Network", "Attempting to connect to: $serverUrl")

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // Background thread -> Switch to UI thread
                runOnUiThread {
                    isStreaming.value = true
                    Toast.makeText(this@MainActivity, "CONNECTED", Toast.LENGTH_SHORT).show()
                }
                Log.d("Network", "Connected Successfully")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                runOnUiThread {
                    isStreaming.value = false
                    Toast.makeText(this@MainActivity, "FAILED: ${t.message}", Toast.LENGTH_LONG).show()
                }
                Log.e("Network", "Connection Error: ${t.message}")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runOnUiThread { isStreaming.value = false }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                runOnUiThread { isStreaming.value = false }
            }
        })
    }

    private fun stopStreaming() {
        isStreaming.value = false
        webSocket?.close(1000, "User clicked stop")
        webSocket = null
        Toast.makeText(this, "Stream Stopped", Toast.LENGTH_SHORT).show()
    }


    private fun processFrameForStreaming(imageProxy: ImageProxy) {
        try {
            // 1. Convert to Bitmap
            val bitmap = imageProxy.toBitmap()

            // 2. Compress and Send
            sendFrameToServer(bitmap)
        } catch (e: Exception) {
            Log.e("Streaming", "Error processing frame", e)
        } finally {
            imageProxy.close()
        }
    }

    private fun sendFrameToServer(bitmap: Bitmap) {
        // Reduce size for mobile data efficiency
        val scaled = Bitmap.createScaledBitmap(bitmap, 480, 640, false)
        val stream = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 70, stream)
        val byteArray = stream.toByteArray()

        webSocket?.send(byteArray.toByteString())
        Log.d("Streaming", "Sent frame: ${byteArray.size} bytes")
    }

    private fun hasRequiredPermissions(): Boolean {
        return CAMERAX_PERMISSIONS.all {
            ContextCompat.checkSelfPermission(applicationContext, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        stopStreaming()
        analysisExecutor.shutdown()
    }

    companion object {
        private val CAMERAX_PERMISSIONS = arrayOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO,
        )
    }
}
