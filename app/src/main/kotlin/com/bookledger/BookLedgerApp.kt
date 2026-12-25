package com.bookledger

import android.app.Application
import com.bookledger.di.AppContainer
import com.bookledger.di.DefaultAppContainer

class BookLedgerApp : Application() {
    lateinit var appContainer: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        appContainer = DefaultAppContainer(this)
    }
}
