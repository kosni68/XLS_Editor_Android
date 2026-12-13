package io.github.kosni68.xlseditor.core

import org.junit.Test
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.net.URL
import java.net.URLClassLoader
import kotlin.test.assertTrue

/**
 * Runs [CompatScenario] with the Java APIs that Android does not have removed from the
 * class path (java.awt, the JDK's StAX implementation...), so a POI code path that needs
 * them fails here rather than on a phone.
 */
class AndroidCompatTest {
    @Test
    fun `scenario runs without the APIs Android lacks`() {
        // Same logging setup as XlsEditorApplication.configureLibraries().
        System.setProperty("log4j.provider", "org.apache.logging.log4j.simple.internal.SimpleProvider")
        System.setProperty("log4j2.loggerContextFactory", "org.apache.logging.log4j.simple.SimpleLoggerContextFactory")
        System.setProperty("log4j2.statusLoggerLevel", "OFF")
        val urls = System.getProperty("java.class.path")
            .split(File.pathSeparator)
            .filter { it.isNotBlank() }
            .map { File(it).toURI().toURL() }
        val loader = AndroidLikeClassLoader(urls.toTypedArray())
        val scenario = Class.forName(CompatScenario::class.java.name, true, loader)
        assertTrue(scenario.classLoader === loader, "scenario must be loaded by the restricted loader")
        val log = try {
            scenario.getMethod("run").invoke(null) as String
        } catch (e: InvocationTargetException) {
            throw AssertionError("scenario failed without the APIs Android lacks", e.targetException)
        }
        println(log)
        assertTrue(log.contains("XLSX password OK"))
    }

    @Test
    fun `restricted loader really hides java awt`() {
        val loader = AndroidLikeClassLoader(emptyArray())
        val hidden = runCatching { loader.loadClass("java.awt.Color") }.isFailure
        assertTrue(hidden)
    }

    /** Child-first loader over the test class path, refusing the packages Android lacks. */
    private class AndroidLikeClassLoader(urls: Array<URL>) : URLClassLoader(urls, getPlatformClassLoader()) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (BLOCKED.any { name.startsWith(it) }) throw ClassNotFoundException("absent on Android: $name")
            synchronized(getClassLoadingLock(name)) {
                findLoadedClass(name)?.let { return it }
                // The app ships the StAX interfaces (stax-api), never the JDK's implementation.
                if (name.startsWith(APP_PROVIDED)) return findClass(name).also { if (resolve) resolveClass(it) }
                if (PLATFORM.any { name.startsWith(it) }) return super.loadClass(name, resolve)
                return try {
                    findClass(name).also { if (resolve) resolveClass(it) }
                } catch (_: ClassNotFoundException) {
                    super.loadClass(name, resolve)
                }
            }
        }

        companion object {
            const val APP_PROVIDED = "javax.xml.stream."
            val BLOCKED = listOf(
                "java.awt.", "javax.imageio.", "javax.swing.", "javax.xml.crypto.",
                "javax.naming.", "java.lang.management.", "javax.management.", "java.rmi.", "javax.script.",
            )
            val PLATFORM = listOf("java.", "javax.", "jdk.", "sun.", "com.sun.", "org.w3c.", "org.xml.")
        }
    }
}
