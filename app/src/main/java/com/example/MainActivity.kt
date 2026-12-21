package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.CoupleRepository
import com.example.data.local.OnlyForUsDatabase
import com.example.data.yandex.YandexSessionStore
import com.example.ui.CoupleApp
import com.example.ui.CoupleViewModel
import com.example.ui.auth.AuthScreen
import com.example.ui.theme.CoupleTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            CoupleTheme {
                AppContent()
            }
        }
    }
}

@Composable
private fun AppContent() {
    val context = LocalContext.current
    val sessionStore = remember(context) { YandexSessionStore(context.applicationContext) }
    var session by remember { mutableStateOf(sessionStore.getSession()) }

    val activeSession = session
    if (activeSession == null) {
        AuthScreen(
            sessionStore = sessionStore,
            onAuthSuccess = { newSession -> session = newSession },
        )
    } else {
        val uid = activeSession.userId
        key(uid) {
            val viewModel: CoupleViewModel = viewModel(
                key = uid,
                factory = viewModelFactory {
                    initializer {
                        val app = checkNotNull(this[APPLICATION_KEY]) {
                            "APPLICATION_KEY missing from CreationExtras"
                        }
                        val database = OnlyForUsDatabase.getInstance(app)
                        CoupleViewModel(
                            repository = CoupleRepository(
                                appContext = app,
                                dao = database.dao(),
                                sessionStore = sessionStore,
                                currentUserId = uid,
                            ),
                            currentUserId = uid,
                        )
                    }
                },
            )
            CoupleApp(
                viewModel = viewModel,
                sessionStore = sessionStore,
                onSignOut = {
                    sessionStore.clearSession()
                    session = null
                },
            )
        }
    }
}
