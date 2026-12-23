package com.gemi.viewer

import android.app.Application
import com.gemi.viewer.data.Db

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Db.init(this)
        com.gemi.viewer.data.Report.init(this)
        com.gemi.viewer.data.Prefs.init(this)
        com.gemi.viewer.book.Images.init(this)
    }
}
