package com.anvret.androidnotes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.anvret.androidnotes.ui.AppNavHost
import com.anvret.androidnotes.ui.theme.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AndroidNotesApp).container
        setContent { AppTheme { AppNavHost(container) } }
    }
}
