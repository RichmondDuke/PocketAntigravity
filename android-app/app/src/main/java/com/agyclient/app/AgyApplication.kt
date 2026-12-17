package com.agyclient.app

import android.app.Application

class AgyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
    }
}
