package com.novainc.nas.core

import java.security.MessageDigest

/** The verify-then-install gate (spec §10.4). Pure decision logic — the
 *  caller supplies facts read from the artefact and the device; the gate
 *  decides. EVERY check must pass; there is no path around this gate and
 *  no override. Fail closed. */
object VerifyGate {

    data class Facts(
        val registryPackageName: String,
        val apkPackageName: String?,
        val registryVersionCode: Long,
        val apkVersionCode: Long?,
        val installedVersionCode: Long?,
        val expectedApkSha256: String,
        val actualApkSha256: String?,
        val registrySignerCertSha256: String,
        val storedSignerPin: String?,
        val apkSignerCertSha256: String?,
        val installedSignerCertSha256: String?,
    )

    sealed class Result {
        object Pass : Result()
        data class Fail(val check: String, val detail: String) : Result()
    }

    fun evaluate(f: Facts): Result {
        if (f.apkPackageName == null || f.apkPackageName != f.registryPackageName) {
            return Result.Fail("package", "APK package '${f.apkPackageName}' does not match registry '${f.registryPackageName}'")
        }
        if (f.apkVersionCode == null || f.apkVersionCode != f.registryVersionCode) {
            return Result.Fail("versionCode", "APK versionCode ${f.apkVersionCode} != registry ${f.registryVersionCode}")
        }
        if (f.installedVersionCode != null && f.apkVersionCode <= f.installedVersionCode) {
            return Result.Fail("monotonic", "APK versionCode ${f.apkVersionCode} is not newer than installed ${f.installedVersionCode}; downgrades and replays are refused")
        }
        if (f.actualApkSha256 == null || !f.actualApkSha256.equals(f.expectedApkSha256, ignoreCase = true)) {
            return Result.Fail("sha256", "APK hash does not match the registry record")
        }
        val signer = f.apkSignerCertSha256
            ?: return Result.Fail("signer", "Could not read the APK signing certificate")
        if (!signer.equals(f.registrySignerCertSha256, ignoreCase = true)) {
            return Result.Fail("signer", "APK signer does not match the registry's recorded signer")
        }
        if (f.storedSignerPin != null && !signer.equals(f.storedSignerPin, ignoreCase = true)) {
            return Result.Fail("signerPin", "APK signer does not match the pinned signer for this app (possible re-signing — see spec §11.3)")
        }
        if (f.installedSignerCertSha256 != null && !signer.equals(f.installedSignerCertSha256, ignoreCase = true)) {
            return Result.Fail("signerInstalled", "APK signer does not match the installed app's signer; Android would reject this update")
        }
        return Result.Pass
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun sha256Hex(file: java.io.File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1024 * 256)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
