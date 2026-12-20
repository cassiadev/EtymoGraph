package io.github.etymograph.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.xr.projected.ProjectedContext
import androidx.xr.projected.experimental.ExperimentalProjectedApi
import io.github.etymograph.App
import io.github.etymograph.QuietButton
import kotlinx.coroutines.launch

@OptIn(ExperimentalProjectedApi::class)
class MainActivity : ComponentActivity() {
    private var isGlassesConnected by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        EtymoSession.ensureLoaded(this)
        observeGlassesConnection()

        setContent {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                App(
                    onLearnedChange = { EtymoSession.updateLearned(this@MainActivity, it) },
                    explorerState = EtymoSession.explorer,
                    onExplorerStateChange = { EtymoSession.updateExplorer(it) },
                    learnedState = EtymoSession.learned,
                    topBarActions = if (isGlassesConnected) {
                        {
                            QuietButton(
                                text = "안경에 투사",
                                onClick = ::launchOnGlasses,
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }

    private fun observeGlassesConnection() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                runCatching {
                    ProjectedContext.isProjectedDeviceConnected(this@MainActivity, coroutineContext)
                        .collect { connected -> isGlassesConnected = connected }
                }.onFailure {
                    isGlassesConnected = false
                }
            }
        }
    }

    private fun launchOnGlasses() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) {
            Toast.makeText(this, "안경 투사는 Android 16(API 36) 이상 호스트 기기에서 지원됩니다.", Toast.LENGTH_SHORT).show()
            return
        }
        runCatching {
            val options = ProjectedContext.createProjectedActivityOptions(this)
            val intent = Intent(this, ProjectedEtymoActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent, options.toBundle())
        }.onFailure { error ->
            Toast.makeText(this, "안경 투사를 시작하지 못했습니다: ${error.localizedMessage ?: error::class.simpleName}", Toast.LENGTH_LONG).show()
        }
    }
}
