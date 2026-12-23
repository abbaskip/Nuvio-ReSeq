package com.nuvio.tv.launcher

import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.util.Date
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

    enum class Result { Enabled, PermissionAllowed, ManualNotifications }
    data class RemoteSetup(val result: RemoteResult, val manualNotifications: Boolean)
    enum class RemoteResult {
        NavigationEnabled, DefaultHome, HomeRedirect, PermissionAllowed, TvUpdateRequired, OwnerProfileRequired,
        ReSeqMissing, NotTv, Denied
    }

    // ADB's TLS library caches its SSL context in this process. Keep the same temporary
    // identity for pairing and retries, and never store its private key on disk.
    private val identity by lazy {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val name = X500Name("CN=ReSeq TV")
        val certificate = JcaX509v3CertificateBuilder(
            name, BigInteger(128, SecureRandom()).setBit(127), Date(now - 86_400_000),
            Date(now + 86_400_000), name, keys.public
        ).build(JcaContentSignerBuilder("SHA256withRSA").build(keys.private))
        keys.private to JcaX509CertificateConverter().getCertificate(certificate)
    }

    fun approveLocal(packageName: String, port: Int, pairingPort: Int?, code: String?) {
        require(packageName == PACKAGE)
        withConnection(LOOPBACK, port, pairingPort, code) { Unit }
    }

    fun enable(packageName: String, port: Int): Result {
        require(packageName == PACKAGE)
        return when (run(LOOPBACK, port, null, null, localCommand)) {
            "RESEQ_ENABLED" -> Result.Enabled
            "RESEQ_ENABLED_MANUAL" -> Result.ManualNotifications
            "RESEQ_ALLOWED" -> Result.PermissionAllowed
            else -> throw IOException("Android did not confirm the permission change")
        }
    }

    fun setUpFromPhone(address: String, port: Int, pairingPort: Int?, code: String?, setHome: Boolean): RemoteSetup {
        require(isLocalAddress(address))
        val command = if (setHome) homeCommand else remoteNavigationCommand
        return parseRemoteSetup(run(address, port, pairingPort, code, command))
    }

    internal fun parseRemoteSetup(response: String): RemoteSetup {
        val result = when (response.removeSuffix("_MANUAL")) {
            "RESEQ_ENABLED" -> RemoteResult.NavigationEnabled
            "RESEQ_DEFAULT" -> RemoteResult.DefaultHome
            "RESEQ_REDIRECT" -> RemoteResult.HomeRedirect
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

    private fun run(address: String, port: Int, pairingPort: Int?, code: String?, command: String): String =
        withConnection(address, port, pairingPort, code) { adb ->
            adb.openStream("shell:$command").use { stream ->
                val result = stream.openInputStream().bufferedReader().useLines { lines ->
                    lines.map(String::trim).firstOrNull { it.startsWith("RESEQ_") }
                }
                when (result) {
                    "RESEQ_MANAGED" -> throw ManagedTvException()
                    "RESEQ_POLICY_UNKNOWN" -> throw TvPolicyUnknownException()
                    null -> throw IOException("The TV did not respond to setup")
                    else -> result
                }
            }
        }

    private fun <T> withConnection(address: String, port: Int, pairingPort: Int?, code: String?,
                                   action: (AbsAdbConnectionManager) -> T): T {
        require(port in 1..65535)
        require(pairingPort == null || pairingPort in 1..65535 && code?.matches(Regex("[0-9]{6}")) == true)
        val adb = object : AbsAdbConnectionManager() {
            override fun getPrivateKey() = identity.first
            override fun getCertificate() = identity.second
            override fun getDeviceName() = "ReSeq-TV"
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
            case ":${'$'}saved:" in *':$SERVICE:'*) on_navigation_enabled; exit;; esac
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
    private val notificationSetup = """
        notify_reseq() {
            am broadcast --user "${'$'}user" -a "${'$'}1" -n '$HOME_SETUP' 2>/dev/null
        }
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

    private val navigationCommand = """
        $verifyDevicePolicy
        $notificationSetup
        on_navigation_enabled() {
            if notify_reseq '${TvHomeSetup.CHECK}' | grep -q 'result=-1.*${TvHomeSetup.HOME_ACTIVE}'; then
                finish_home_setup RESEQ_ENABLED
            else
                echo RESEQ_ENABLED
            fi
        }
        $enablePermissions
    """.trimIndent()

    internal val localCommand = "$currentUser\n$navigationCommand"
    internal val remoteNavigationCommand = "$currentUser\n$verifyTv\n$navigationCommand"

    // Drop indentation so the shell request fits older ADB transports' 4 KiB limit.
    internal val homeCommand = """
        $currentUser
        $verifyTv
        $verifyDevicePolicy

        reseq_is_home() {
            cmd package resolve-activity --brief --user "${'$'}user" \
                -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | grep -Fxq '$HOME'
        }
        $notificationSetup
        check=${'$'}(notify_reseq '${TvHomeSetup.CHECK}')
        case "${'$'}check" in
            *'Broadcast completed: result=-1'*) ;;
            *'Broadcast completed: result=1'*) echo RESEQ_OWNER_PROFILE; exit;;
            *) echo RESEQ_UPDATE; exit;;
        esac

        on_navigation_enabled() {
            if ! notify_reseq '${TvHomeSetup.ENABLE}' | grep -q 'Broadcast completed: result=-1'; then
                echo RESEQ_DENIED; return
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
        }

        $enablePermissions
    """.trim().lines().joinToString("\n") { it.trimStart() }

    class ManagedTvException : IOException()
    class TvPolicyUnknownException : IOException()
}
