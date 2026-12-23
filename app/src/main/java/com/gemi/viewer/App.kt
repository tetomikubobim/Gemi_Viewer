package com.gemi.viewer

import android.app.Application
import com.gemi.viewer.data.Db

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Db.init(this)
        com.gemi.viewer.data.Prefs.init(this)
        com.gemi.viewer.data.Update.init(this)
        com.gemi.viewer.data.Report.init(this)
        Thread { runCatching { com.gemi.viewer.data.Update.schedule(this) }; com.gemi.viewer.data.Update.checkQuietly() }.start()
        com.gemi.viewer.book.Images.init(this)
    }
}
