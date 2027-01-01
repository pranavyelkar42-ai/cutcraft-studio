package com.cutcraft.studio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.cutcraft.studio.ui.CutCraftApp
import com.cutcraft.studio.ui.CutCraftTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CutCraftTheme {
                CutCraftApp()
            }
        }
    }
}
