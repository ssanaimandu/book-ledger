package com.bookledger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.bookledger.ui.navigation.BookLedgerAppRoot
import com.bookledger.ui.theme.BookLedgerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val appContainer = (application as BookLedgerApp).appContainer
        setContent {
            BookLedgerTheme {
                BookLedgerAppRoot(appContainer = appContainer)
            }
        }
    }
}
