package com.nuvio.tv.data.cw

import android.system.Os
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Host filesystem equivalent of Android's native rename(2), including on Windows. */
class AndroidAtomicRenameRule : TestWatcher() {
    override fun starting(description: Description) {
        mockkStatic(Os::class)
        every { Os.rename(any(), any()) } answers {
            val source = File(firstArg<String>()).toPath()
            val target = File(secondArg<String>()).toPath()
            // Windows readers can briefly deny replacement of their open file. Android
            // rename(2) allows that reader to finish reading the previous revision.
            val windows = File.separatorChar == '\\'
            for (attempt in 0..10) {
                try {
                    Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    break
                } catch (error: AccessDeniedException) {
                    if (!windows || attempt == 10) throw error
                    Thread.sleep(20)
                }
            }
            Unit
        }
    }

    override fun finished(description: Description) = unmockkStatic(Os::class)
}
