package com.nuvio.tv.launcher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class NavigationRecoveryTest {
    private val adb = LocalNavigationAdb

    @Test fun everySetupPathRequiresLiveNavigationBeforeFinishing() {
        for ((remote, home) in listOf(false to false, true to false, true to true)) {
            val commands = mutableListOf<String>()
            val result = adb.setup(remote, home) {
                commands += it
                if (commands.size == 1) "RESEQ_READY_10" else "RESEQ_NOT_CONNECTED"
            }
            assertEquals(LocalNavigationAdb.RemoteResult.NotConnected, adb.parseRemoteSetup(result).result)
            assertEquals(listOf(adb.prepareCommand(remote, home), adb.connectionCommand(10)), commands)
            commands.clear()
            val replies = listOf("RESEQ_READY_10", "RESEQ_CONNECTED", if (home) "RESEQ_REDIRECT" else "RESEQ_ENABLED")
            assertEquals(replies.last(), adb.setup(remote, home) {
                commands += it
                replies[commands.lastIndex]
            })
            assertEquals(adb.finishCommand(10, home), commands.last())
            commands.forEach { assertTrue("shell:$it".toByteArray().size < 4096) }
        }
    }

    @Test fun blockedSetupNeverAttemptsRecovery() {
        for (reply in listOf("RESEQ_OWNER_PROFILE", "RESEQ_MISSING", "RESEQ_ALLOWED", "RESEQ_DENIED")) {
            var calls = 0
            assertEquals(reply, adb.setup(true, true) { calls++; reply })
            assertEquals(1, calls)
        }
    }

    @Test fun healthyOrSlowServiceIsNotRestarted() {
        assertEquals(listOf("RESEQ_CONNECTED"), simulate("healthy"))
        assertEquals(listOf("RESEQ_CONNECTED"), simulate("slow"))
    }

    @Test fun staleBindingIsRestartedOnceWithoutDisablingAnotherService() {
        assertEquals(listOf("write reader:other", "write reader:$service:other", "RESEQ_CONNECTED"), simulate("dead"))
        assertEquals(listOf("write reader:other", "write reader:$service:other", "RESEQ_NOT_CONNECTED"), simulate("stuck"))
    }

    @Test fun restartsTheOnlyServiceAndKeepsConcurrentChangesToOtherServices() {
        assertEquals(listOf("delete", "write $service", "RESEQ_CONNECTED"), simulate("alone"))
        assertEquals(listOf("write reader:other", "write reader:new:$service", "RESEQ_CONNECTED"), simulate("changed"))
    }

    @Test fun directStatusWorksEvenWithoutAndroidDiagnostics() {
        assertEquals(listOf("RESEQ_CONNECTED"), simulate("direct"))
        assertEquals(listOf("write reader:other", "write reader:$service:other", "RESEQ_CONNECTED"), simulate("directDead"))
    }

    @Test fun unknownStatusOrRevokedServiceIsLeftAlone() {
        assertEquals(listOf("RESEQ_NOT_CONNECTED"), simulate("unknown"))
        assertEquals(listOf("RESEQ_NOT_CONNECTED"), simulate("revoked"))
    }

    private val service = "io.github.abbaskip.nuvioreseq/com.nuvio.tv.launcher.TvKeys"

    // Run the production shell with fake Android commands, including an unrelated user's live service.
    private fun simulate(mode: String): List<String> {
        val sh = listOf("/bin/sh", "C:/Program Files/Git/bin/sh.exe").map(::File).firstOrNull { it.isFile }
        assumeTrue("Requires a POSIX shell", sh != null)
        val script = $$"""
            mode=$$mode
            enabled=reader:$$service:other
            [ "$mode" = alone ] && enabled=$$service
            [ "$mode" = revoked ] && enabled=reader
            am() {
                if [ "$1" = get-current-user ]; then echo 10; return; fi
                case "$mode:$restored" in
                    direct:*|directDead:yes) echo 'Broadcast completed: result=-1, data="RESEQ_CONNECTED"';;
                    directDead:*) echo 'Broadcast completed: result=-1, data="RESEQ_DISCONNECTED"';;
                esac
            }
            sleep() {
                waited=yes
                if [ "$mode:$enabled" = changed:reader:other ]; then enabled=reader:new; fi
            }
            settings() {
                case "$3:$5" in
                    delete:enabled_accessibility_services) enabled=null; echo delete >&2;;
                    get:enabled_accessibility_services) echo "$enabled";;
                    put:enabled_accessibility_services) enabled=$6; echo "write $enabled";;
                    put:accessibility_enabled) restored=yes;;
                    *) echo unexpected; return 1;;
                esac
            }
            dumpsys() {
                case "$mode" in unknown|direct*) return 1;; esac
                live='Service[label=ReSeq TV navigation, feedbackType[FEEDBACK_GENERIC]]'
                bound='Service[label=Reader, feedbackType[FEEDBACK_GENERIC]]'
                case "$mode:$waited:$restored" in
                    healthy:*|slow:yes:*|dead:*:yes|alone:*:yes|changed:*:yes) bound="$bound,$live";;
                esac
                echo "attributes:{id=10, visible=true}"
                echo "    Bound services:{$bound}"
                echo "    Enabled services:{$enabled}"
                echo "attributes:{id=11, visible=false}"
                echo "    Bound services:{$live}"
                echo "    Enabled services:{$svc}"
            }
        """.trimIndent() + "\n" + adb.connectionCommand(10) + "\n"
        val process = ProcessBuilder(sh!!.path, "-s").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write(script) }
        return process.inputStream.bufferedReader().use { it.readLines() }
    }
}
