package com.nuvio.tv.launcher

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

internal object LocalNavigationAdb {
    private const val LOOPBACK = "127.0.0.1"
    const val NETWORK_PORT = 5555
    private const val PACKAGE = "io.github.abbaskip.nuvioreseq"
    private const val OP = "ACCESS_RESTRICTED_SETTINGS"
    private const val SERVICE = "$PACKAGE/com.nuvio.tv.launcher.TvKeys"
    private const val NOTIFICATIONS = "$PACKAGE/com.nuvio.tv.launcher.TvSessions"
    private const val HOME = "$PACKAGE/com.nuvio.tv.launcher.TvHome"
    private const val HOME_SETUP = "$PACKAGE/com.nuvio.tv.launcher.TvHomeSetup"

    enum class Result { Enabled, PermissionAllowed, ManualNotifications, NotConnected }
    data class RemoteSetup(val result: RemoteResult, val manualNotifications: Boolean)
    enum class RemoteResult {
        NavigationEnabled, DefaultHome, HomeRedirect, PermissionAllowed, TvUpdateRequired, OwnerProfileRequired,
        ReSeqMissing, NotTv, Denied, NotConnected
    }

    private val identities = AdbIdentityStore()

    // A previously paired client only needs the current wireless connection port.
    fun validPairing(port: Int, pairingPort: String, code: String): Boolean =
        (pairingPort.isEmpty() && code.isEmpty()) ||
            (pairingPort.toIntOrNull()?.let { it in 1..65535 && it != port } == true &&
                code.matches(Regex("[0-9]{6}")))

    fun approveLocal(context: Context, port: Int, pairingPort: Int?, code: String?) {
        require(context.packageName == PACKAGE)
        withConnection(context, LOOPBACK, port, pairingPort, code) { Unit }
    }

    fun enable(context: Context, port: Int): Result {
        require(context.packageName == PACKAGE)
        return when (run(context, LOOPBACK, port, null, null, remote = false, setHome = false)) {
            "RESEQ_ENABLED" -> Result.Enabled
            "RESEQ_ENABLED_MANUAL" -> Result.ManualNotifications
            "RESEQ_NOT_CONNECTED" -> Result.NotConnected
            "RESEQ_ALLOWED" -> Result.PermissionAllowed
            else -> throw IOException("Android did not confirm the permission change")
        }
    }

    fun setUpFromPhone(context: Context, address: String, port: Int, pairingPort: Int?, code: String?, setHome: Boolean): RemoteSetup {
        require(isLocalAddress(address))
        return parseRemoteSetup(run(context, address, port, pairingPort, code, remote = true, setHome = setHome))
    }

    internal fun parseRemoteSetup(response: String): RemoteSetup {
        val result = when (response.removeSuffix("_MANUAL")) {
            "RESEQ_ENABLED" -> RemoteResult.NavigationEnabled
            "RESEQ_DEFAULT" -> RemoteResult.DefaultHome
            "RESEQ_REDIRECT" -> RemoteResult.HomeRedirect
            "RESEQ_NOT_CONNECTED" -> RemoteResult.NotConnected
            "RESEQ_ALLOWED" -> RemoteResult.PermissionAllowed
            "RESEQ_UPDATE" -> RemoteResult.TvUpdateRequired
            "RESEQ_OWNER_PROFILE" -> RemoteResult.OwnerProfileRequired
            "RESEQ_MISSING" -> RemoteResult.ReSeqMissing
            "RESEQ_NOT_TV" -> RemoteResult.NotTv
            "RESEQ_DENIED" -> RemoteResult.Denied
            else -> throw IOException("The TV did not confirm ReSeq setup")
        }
        return RemoteSetup(result, response.endsWith("_MANUAL"))
    }

    fun isLocalAddress(address: String): Boolean {
        val parts = address.split('.')
        if (parts.size != 4 || parts.any { !it.matches(Regex("0|[1-9][0-9]{0,2}")) }) return false
        val bytes = parts.map { it.toInt() }
        if (bytes.any { it !in 0..255 }) return false
        val ip = InetAddress.getByAddress(ByteArray(4) { bytes[it].toByte() })
        return ip.isSiteLocalAddress || ip.isLinkLocalAddress
    }

    private fun run(context: Context, address: String, port: Int, pairingPort: Int?, code: String?,
                    remote: Boolean, setHome: Boolean): String =
        withConnection(context, address, port, pairingPort, code) { adb ->
            setup(remote, setHome) { command ->
                adb.openStream("shell:$command").use { stream ->
                    stream.openInputStream().bufferedReader().useLines { lines ->
                        lines.map(String::trim).firstOrNull { it.startsWith("RESEQ_") }
                    } ?: throw IOException("The TV did not respond to setup")
                }
            }
        }

    // Use separate streams on the same approved connection to stay below the legacy 4 KiB limit.
    internal fun setup(remote: Boolean, setHome: Boolean, shell: (String) -> String): String {
        val reply = shell(prepareCommand(remote, setHome))
        when (reply) {
            "RESEQ_MANAGED" -> throw ManagedTvException()
            "RESEQ_POLICY_UNKNOWN" -> throw TvPolicyUnknownException()
        }
        if (!reply.startsWith("RESEQ_READY_")) return reply
        val user = reply.removePrefix("RESEQ_READY_").toIntOrNull()?.takeIf { it >= 0 } ?: return "RESEQ_DENIED"
        if (shell(connectionCommand(user)) != "RESEQ_CONNECTED") return "RESEQ_NOT_CONNECTED"
        return shell(finishCommand(user, setHome))
    }

    private fun <T> withConnection(context: Context, address: String, port: Int, pairingPort: Int?, code: String?,
                                   action: (AbsAdbConnectionManager) -> T): T {
        require(port in 1..65535)
        require(pairingPort == null || pairingPort in 1..65535 && code?.matches(Regex("[0-9]{6}")) == true)
        val identity = identities.load(context.applicationContext)
        val adb = object : AbsAdbConnectionManager() {
            override fun getPrivateKey() = identity.privateKey
            override fun getCertificate() = identity.certificate
            override fun getDeviceName() = if (context.packageName == PACKAGE) "ReSeq-TV" else "ReSeq-Mobile"
        }
        adb.setApi(Build.VERSION.SDK_INT)
        adb.setTimeout(45, TimeUnit.SECONDS)
        try {
            if (pairingPort != null && code != null && !adb.pair(address, pairingPort, code)) {
                throw IOException("Pairing failed")
            }
            if (!adb.connect(address, port)) throw IOException("Connection failed")
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            return action(adb)
        } finally {
            adb.disconnect()
        }
    }

    private val currentUser = """
        user=${'$'}(am get-current-user)
        case "${'$'}user" in ''|*[!0-9]*) echo RESEQ_DENIED; exit;; esac
    """.trimIndent()

    private val allowRestrictedSettings = """
        if ! cmd appops set --user "${'$'}user" $PACKAGE $OP allow ||
            ! cmd appops get --user "${'$'}user" $PACKAGE $OP | grep -q '^$OP: allow'; then
            echo RESEQ_DENIED; exit
        fi
        fallback=RESEQ_ALLOWED
    """.trimIndent()

    private val enableService = """
        services=${'$'}(settings --user "${'$'}user" get secure enabled_accessibility_services) || { echo "${'$'}fallback"; exit; }
        case "${'$'}services" in
            ''|null) updated='$SERVICE';;
            *) case ":${'$'}services:" in
                *':$SERVICE:'*) updated="${'$'}services";;
                *) updated="${'$'}services:$SERVICE";;
            esac;;
        esac
        if { [ "${'$'}updated" = "${'$'}services" ] ||
             settings --user "${'$'}user" put secure enabled_accessibility_services "${'$'}updated"; } &&
            settings --user "${'$'}user" put secure accessibility_enabled 1 &&
            [ "${'$'}(settings --user "${'$'}user" get secure accessibility_enabled)" = 1 ]; then
            saved=${'$'}(settings --user "${'$'}user" get secure enabled_accessibility_services)
            case ":${'$'}saved:" in *':$SERVICE:'*) echo "RESEQ_READY_${'$'}user"; exit;; esac
        fi
        echo "${'$'}fallback"
    """.trimIndent()

    private val verifyTv = """
        if ! pm list features | grep -Eq '^feature:(amazon[.]hardware[.]fire_tv|android[.]software[.]leanback|android[.]hardware[.]type[.]television)${'$'}'; then
            echo RESEQ_NOT_TV; exit
        fi
        if ! pm path --user "${'$'}user" $PACKAGE | grep -q '^package:'; then echo RESEQ_MISSING; exit; fi
    """.trimIndent()

    private val verifyDevicePolicy = """
        sdk=${'$'}(getprop ro.build.version.sdk)
        case "${'$'}sdk" in ''|*[!0-9]*) echo RESEQ_DENIED; exit;; esac
        if [ "${'$'}sdk" -ge 31 ]; then
            owners=${'$'}(dpm list-owners 2>/dev/null) || { echo RESEQ_POLICY_UNKNOWN; exit; }
            case "${'$'}owners" in
                'no owners') ;;
                *DeviceOwner*|*ProfileOwner*) echo RESEQ_MANAGED; exit;;
                *) echo RESEQ_POLICY_UNKNOWN; exit;;
            esac
        else
            # Android 11 and earlier have no list-owners command.
            policy=${'$'}(dumpsys device_policy) || { echo RESEQ_POLICY_UNKNOWN; exit; }
            if ! printf '%s\n' "${'$'}policy" | grep -q '^Current Device Policy Manager state:'; then
                echo RESEQ_POLICY_UNKNOWN; exit
            fi
            if printf '%s\n' "${'$'}policy" | grep -Eqi '^[[:space:]]*(Device Owner:|Profile Owner([[:space:]]|:))'; then
                echo RESEQ_MANAGED; exit
            fi
        fi
    """.trimIndent()

    private val enablePermissions = """
        fallback=RESEQ_DENIED
        if [ "${'$'}sdk" -ge 33 ]; then
            $allowRestrictedSettings
        fi
        $enableService
    """.trimIndent()

    // Avoid replacing the user's other listeners. Some TV builds accept the command
    // but silently deny the grant, so report a manual step separately from Home.
    private val notifyReSeq = """
        notify_reseq() {
            am broadcast --user "${'$'}user" -a "${'$'}1" -n '$HOME_SETUP' 2>/dev/null
        }
    """.trimIndent()

    private val notificationSetup = """
        has_listener() {
            listeners=${'$'}(settings --user "${'$'}user" get secure enabled_notification_listeners)
            case ":${'$'}listeners:" in *':$NOTIFICATIONS:'*) return 0;; *) return 1;; esac
        }
        finish_home_setup() {
            case "${'$'}check" in *'${TvHomeSetup.PILL_HIDDEN}'*) echo "${'$'}1"; return;; esac
            if ! has_listener; then
                cmd notification allow_listener '$NOTIFICATIONS' "${'$'}user" >/dev/null 2>&1
                has_listener || sleep 1
            fi
            if has_listener; then echo "${'$'}1"; else echo "${'$'}{1}_MANUAL"; fi
        }
    """.trimIndent()

    // Ask the service's process first. Earlier releases (including 2.7.0) need Android's
    // bound list. A missing or unrecognised report is never evidence of a dead service.
    internal fun connectionCommand(user: Int) = $$"""
        user=$$user
        svc='$$SERVICE'
        key=enabled_accessibility_services
        failed() { echo RESEQ_NOT_CONNECTED; exit; }
        read_services() { settings --user "$user" get secure "$key"; }
        check_binding() {
            [ "$(am get-current-user)" = "$user" ] || failed
            if [ "$legacy" != yes ]; then
                status=$(am broadcast --user "$user" -a '$${TvHomeSetup.NAVIGATION_STATUS}' -n '$$HOME_SETUP' 2>/dev/null)
                case "$status" in
                    *'result=-1'*'$${TvHomeSetup.CONNECTED}'*) echo RESEQ_CONNECTED; exit;;
                    *'result=-1'*'$${TvHomeSetup.DISCONNECTED}'*) return;;
                    *) legacy=yes;;
                esac
            fi
            state=$(dumpsys accessibility | sed -n "/attributes:{id=$user,/,/Enabled services:/p")
            bound=$(printf '%s\n' "$state" | grep -iE '^[[:space:]]*Bound services:')
            case "$bound" in
                *'label=ReSeq TV navigation,'*|*"$svc"*) echo RESEQ_CONNECTED; exit;;
                *'{}'*|*'Service[label='*) ;;
                *) failed;;
            esac
        }
        check_binding
        for delay in 1 2 3 4; do sleep "$delay"; check_binding; done

        # Restore in this same shell even if the phone disconnects. Re-read the list
        # to keep changes to other services made during the restart.
        restore() {
            now=$(read_services) || return 1
            if [ "$now" = "$others" ] || { [ -z "$others" ] && [ "$now" = null ]; }; then
                now="$saved"
                settings --user "$user" put secure "$key" "$now" || return 1
            else
                case ":$now:" in
                    *":$svc:"*) ;;
                    *) [ "$now" = null ] && now=""
                       settings --user "$user" put secure "$key" "${now:+$now:}$svc" || return 1;;
                esac
            fi
            settings --user "$user" put secure accessibility_enabled 1
        }
        saved=$(read_services) || failed
        case ":$saved:" in *":$svc:"*) ;; *) failed;; esac
        others=""
        oldIFS=$IFS
        IFS=:
        set -f
        for item in $saved; do
            if [ -n "$item" ] && [ "$item" != "$svc" ]; then others="${others:+$others:}$item"; fi
        done
        IFS=$oldIFS
        trap 'restore' EXIT
        trap 'exit' HUP INT TERM
        if [ -z "$others" ]; then
            settings --user "$user" delete secure "$key" >/dev/null || failed
        else
            settings --user "$user" put secure "$key" "$others" || failed
        fi
        sleep 1
        restore || failed
        trap - EXIT HUP INT TERM
        for delay in 1 1 2 3 3; do sleep "$delay"; check_binding; done
        failed
    """.trimIndent()

    private val checkOwner = """
        check=${'$'}(notify_reseq '${TvHomeSetup.CHECK}')
        case "${'$'}check" in
            *'Broadcast completed: result=-1'*) ;;
            *'Broadcast completed: result=1'*) echo RESEQ_OWNER_PROFILE; exit;;
            *) echo RESEQ_UPDATE; exit;;
        esac
    """.trimIndent()

    internal fun prepareCommand(remote: Boolean, setHome: Boolean) = buildString {
        appendLine(currentUser)
        if (remote) appendLine(verifyTv)
        appendLine(verifyDevicePolicy)
        if (setHome) {
            appendLine(notifyReSeq)
            appendLine(checkOwner)
        }
        appendLine(enablePermissions)
    }.lines().joinToString("\n") { it.trimStart() }

    private val finishNavigation = """
        if notify_reseq '${TvHomeSetup.CHECK}' | grep -q 'result=-1.*${TvHomeSetup.HOME_ACTIVE}'; then
            finish_home_setup RESEQ_ENABLED
        else
            echo RESEQ_ENABLED
        fi
    """.trimIndent()

    private val finishHome = """
        $checkOwner
        reseq_is_home() {
            cmd package resolve-activity --brief --user "${'$'}user" \
                -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | grep -Fxq '$HOME'
        }
        if ! notify_reseq '${TvHomeSetup.ENABLE}' | grep -q 'Broadcast completed: result=-1'; then
            echo RESEQ_DENIED; exit
        fi
        if ! reseq_is_home; then
            cmd package set-home-activity --user "${'$'}user" '$HOME' >/dev/null 2>&1
        fi
        if reseq_is_home; then
            finish_home_setup RESEQ_DEFAULT
        elif notify_reseq '${TvHomeSetup.OVERRIDE}' | grep -q 'Broadcast completed: result=-1'; then
            finish_home_setup RESEQ_REDIRECT
        else
            echo RESEQ_DENIED
        fi
    """.trimIndent()

    internal fun finishCommand(user: Int, setHome: Boolean) = $$"""
        $$currentUser
        [ "$user" = "$$user" ] || { echo RESEQ_DENIED; exit; }
        $$notifyReSeq
        $$notificationSetup
        $${if (setHome) finishHome else finishNavigation}
    """.trimIndent()

    class ManagedTvException : IOException()
    class TvPolicyUnknownException : IOException()
}
