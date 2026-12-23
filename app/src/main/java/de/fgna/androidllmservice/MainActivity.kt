package de.fgna.androidllmservice

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import de.fgna.androidllmservice.ui.LlmServiceTheme

class MainActivity : ComponentActivity() {
    private val onDevice: OnDeviceViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val networkGrant = NetworkClientGrant(this)
        val lanProvider = LanInferenceProvider(this)
        val agentProvider = LanInferenceProvider(this, agent = true)
        setContent {
            LlmServiceTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppScreen(onDevice, networkGrant, lanProvider, agentProvider)
                }
            }
        }
    }
}
