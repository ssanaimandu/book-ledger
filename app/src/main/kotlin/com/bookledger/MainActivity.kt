package com.bookledger

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.bookledger.ui.navigation.BookLedgerAppRoot
import com.bookledger.ui.theme.AppThemeStyle
import com.bookledger.ui.theme.BookLedgerTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appContainer = (application as BookLedgerApp).appContainer

        lifecycleScope.launch(Dispatchers.IO) {
            val settings = appContainer.userPreferences.getDueDateAlarmSettings()
            val books = appContainer.bookRepository.findBooksWithDueDate()
            appContainer.dueDateAlarmScheduler.rescheduleAll(books, settings)
            appContainer.syncFamilyShelfSafely()
        }

        setContent {
            val themeStyle by appContainer.userPreferences.appThemeStyle
                .collectAsStateWithLifecycle(initialValue = AppThemeStyle.EDITORIAL_BOOKSTORE)
            val systemDark = isSystemInDarkTheme()
            val effectiveDark = if (themeStyle == AppThemeStyle.DYNAMIC_EXPRESSIVE) {
                systemDark
            } else {
                themeStyle.isDark
            }

            LaunchedEffect(effectiveDark) {
                if (effectiveDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    )
                }
            }

            BookLedgerTheme(themeStyle = themeStyle, darkTheme = systemDark) {
                BookLedgerAppRoot(appContainer = appContainer)
            }
        }
    }
}
