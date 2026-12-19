package com.example

import android.app.Application
import com.example.di.AppContainer

class ShioriBunkoApplication : Application() {
    val appContainer: AppContainer by lazy {
        AppContainer.getInstance(this)
    }
}
