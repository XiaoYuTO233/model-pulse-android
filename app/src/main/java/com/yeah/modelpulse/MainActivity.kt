package com.yeah.modelpulse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.yeah.modelpulse.ui.ModelPulseRoot
import com.yeah.modelpulse.ui.theme.ModelPulseTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ModelPulseTheme {
                ModelPulseRoot()
            }
        }
    }
}
