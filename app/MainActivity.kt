package com.pribadi.teledrive

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pribadi.teledrive.ui.screens.MainScreen
import com.pribadi.teledrive.ui.theme.TeleDriveTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TeleDriveTheme {
                val vm: DriveViewModel = viewModel()
                MainScreen(vm)
            }
        }
    }
}
