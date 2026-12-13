package io.github.kosni68.xlseditor

import android.app.Application
import io.github.kosni68.xlseditor.data.DocumentFiles
import io.github.kosni68.xlseditor.data.RecentFiles

class XlsEditorApplication : Application() {
    lateinit var files: DocumentFiles
        private set
    lateinit var recents: RecentFiles
        private set

    override fun onCreate() {
        super.onCreate()
        configureLibraries()
        files = DocumentFiles(this)
        recents = RecentFiles(this)
    }

    companion object {
        /**
         * Apache POI logs through the log4j API, which ships without a logging backend:
         * point it at its built-in simple logger instead of letting it search for one.
         */
        fun configureLibraries() {
            System.setProperty("log4j.provider", "org.apache.logging.log4j.simple.internal.SimpleProvider")
            System.setProperty("log4j2.loggerContextFactory", "org.apache.logging.log4j.simple.SimpleLoggerContextFactory")
            System.setProperty("log4j2.statusLoggerLevel", "OFF")
        }
    }
}
