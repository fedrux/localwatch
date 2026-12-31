package org.localwatch.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.localwatch.app.ui.LocalWatchApp

class MainActivity : ComponentActivity() {
    private val viewModel: LocalWatchViewModel by viewModels {
        viewModelFactory {
            initializer { LocalWatchViewModel(this@MainActivity.application) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LocalWatchApp(viewModel) }
    }
}
