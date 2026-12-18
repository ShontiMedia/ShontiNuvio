package com.nuvio.tv.shonti.launcher.phonesetup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.nuvio.tv.shonti.launcher.ShontiLauncher
import com.nuvio.tv.shonti.launcher.ShontiLauncherService
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import java.io.ByteArrayInputStream
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Connects to this TV's own debugging service over 127.0.0.1 and runs [HomeSetupCommands].
 * Adapted from NuvioTVLauncher's LoopbackAdbSetup (github.com/Br0ck25/NuvioTVLauncher, GPL-3.0).
 *
 * The adb identity is made for one run and never saved, so ShontiNuvio keeps no way into the TV's debugging
 * afterwards: what stays is only the permission to switch its own Home button service back on.
 */
internal class LoopbackHomeSetupAdb(private val context: Context) : HomeSetupAdb {

    override fun enableHomeButton(pairingPort: Int?, code: String?) {
        OneTimeAdb().use { adb ->
            adb.setApi(Build.VERSION.SDK_INT)
            adb.setTimeout(15, TimeUnit.SECONDS)
            if (code != null) pair(adb, pairingPort, code)
            connect(adb, withCode = code != null)
            enable(adb)
        }
    }

    private fun pair(adb: AbsAdbConnectionManager, port: Int?, code: String) {
        if (port == null) throw HomeSetupException(HomeSetupProblem.NO_PAIRING_WINDOW)
        val paired = try {
            adb.pair("127.0.0.1", port, code)
        } catch (e: InterruptedException) {
            throw e
        } catch (e: ConnectException) {
            throw HomeSetupException(HomeSetupProblem.NO_PAIRING_WINDOW, e)
        } catch (e: Exception) {
            throw HomeSetupException(HomeSetupProblem.WRONG_CODE, e)
        }
        if (!paired) throw HomeSetupException(HomeSetupProblem.WRONG_CODE)
    }

    private fun connect(adb: AbsAdbConnectionManager, withCode: Boolean) {
        val connected = try {
            if (withCode) {
                adb.connectTls(context, 15_000)
            } else {
                // The TV asks "allow debugging?" and this waits for the answer on the remote.
                adb.setTimeout(90, TimeUnit.SECONDS)
                adb.connect("127.0.0.1", TvDebugging.NETWORK_PORT)
            }
        } catch (e: InterruptedException) {
            throw e
        } catch (e: AdbPairingRequiredException) {
            throw HomeSetupException(if (withCode) HomeSetupProblem.WRONG_CODE else HomeSetupProblem.NOT_ALLOWED, e)
        } catch (e: ConnectException) {
            throw HomeSetupException(HomeSetupProblem.NO_DEBUGGING, e)
        } catch (e: Exception) {
            throw HomeSetupException(if (withCode) HomeSetupProblem.NO_DEBUGGING else HomeSetupProblem.NOT_ALLOWED, e)
        }
        if (!connected) throw HomeSetupException(if (withCode) HomeSetupProblem.NO_DEBUGGING else HomeSetupProblem.NOT_ALLOWED)
    }

    private fun enable(adb: AbsAdbConnectionManager) {
        val pkg = context.packageName
        shell(adb, HomeSetupCommands.grantSecureSettings(pkg))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) shell(adb, HomeSetupCommands.liftRestriction(pkg))
        val current = shell(adb, HomeSetupCommands.READ_SERVICES)
        if (ShontiLauncher.isServiceEnabled(context) && !ShontiLauncher.operational.value) {
            // On in the list, but Android never started it: take it out first, or writing the same list does nothing.
            val rest = HomeSetupCommands.withoutService(current, pkg, ShontiLauncherService::class.java.name)
            shell(adb, rest?.let(HomeSetupCommands::writeServices) ?: HomeSetupCommands.CLEAR_SERVICES)
            Thread.sleep(700)
        }
        // Once the service starts it opens ShontiNuvio's Home, so the person sees that it worked.
        ShontiLauncher.expectReturnFromSettings(context)
        shell(adb, HomeSetupCommands.writeServices(HomeSetupCommands.withService(current, pkg, ShontiLauncherService::class.java.name)))
        shell(adb, HomeSetupCommands.ACCESSIBILITY_ON)
        // The results count, not the commands' output (they print nothing when they work).
        val granted = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        Log.i(TAG, "Home button service on: ${ShontiLauncher.isServiceEnabled(context)}, can repair itself: $granted")
        if (!ShontiLauncher.isServiceEnabled(context)) throw HomeSetupException(HomeSetupProblem.REFUSED)
    }

    private fun shell(adb: AbsAdbConnectionManager, command: String): String = adb.openStream("shell:$command").use { stream ->
        val output = StringBuilder()
        val buffer = ByteArray(1024)
        val input = stream.openInputStream()
        try {
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.append(String(buffer, 0, count))
            }
        } catch (_: IOException) {
            // libadb throws instead of returning -1 when the command has ended: the normal end of every command.
        }
        output.toString().trim()
    }

    private companion object {
        const val TAG = "HomePhoneSetup"
    }
}

/** An adb connection with an identity that lives only in memory. */
private class OneTimeAdb : AbsAdbConnectionManager() {
    private val key: PrivateKey
    private val certificate: Certificate

    init {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
        // Android's own "BC" provider has no SHA256withRSA: build the certificate with BouncyCastle's ASN.1 classes
        // and sign it with the platform's default provider.
        val name = X500Name("CN=ShontiNuvio")
        val now = System.currentTimeMillis()
        val algorithm = AlgorithmIdentifier(PKCSObjectIdentifiers.sha256WithRSAEncryption, DERNull.INSTANCE)
        val body = V3TBSCertificateGenerator().apply {
            setSerialNumber(ASN1Integer(BigInteger.valueOf(now)))
            setIssuer(name)
            setSubject(name)
            setStartDate(Time(Date(now - TimeUnit.DAYS.toMillis(1))))
            setEndDate(Time(Date(now + TimeUnit.DAYS.toMillis(365))))
            setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(pair.public.encoded))
            setSignature(algorithm)
        }.generateTBSCertificate()
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(body.getEncoded(ASN1Encoding.DER))
            sign()
        }
        val der = DERSequence(
            ASN1EncodableVector().apply {
                add(body)
                add(algorithm)
                add(DERBitString(signature))
            }
        ).getEncoded(ASN1Encoding.DER)
        key = pair.private
        certificate = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der))
    }

    override fun getPrivateKey(): PrivateKey = key
    override fun getCertificate(): Certificate = certificate
    override fun getDeviceName(): String = "ShontiNuvio"
}
