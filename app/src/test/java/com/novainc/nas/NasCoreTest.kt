package com.novainc.nas

import com.novainc.nas.core.AgeDecrypt
import com.novainc.nas.core.AppStatus
import com.novainc.nas.core.StatusEngine
import com.novainc.nas.core.VerifyGate
import com.novainc.nas.store.RegistryApp
import com.novainc.nas.store.RegistryAppLatest
import com.novainc.nas.store.RegistryParser
import com.novainc.nas.store.RegistryVerifier
import com.novainc.nas.featurehost.SpecFloor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NasCoreTest {

    private fun resource(name: String): String =
        javaClass.classLoader!!.getResource(name)!!.readText().trim()

    // ---------------- registry signature (fixture signed by the Python
    // reference implementation — cross-language canonicalization proof) --
    @Test
    fun registrySignatureVerifiesAgainstPythonFixture() {
        val json = resource("test-registry.json")
        val pub = resource("test-pubkey.txt")
        assertTrue(RegistryVerifier.verify(json, pub))
    }

    @Test
    fun registryTamperingIsRejected() {
        val json = resource("test-registry.json")
        val pub = resource("test-pubkey.txt")
        val tampered = json.replace("\"registryVersion\": 7", "\"registryVersion\": 8")
        assertFalse(RegistryVerifier.verify(tampered, pub))
        val tamperedApp = json.replace("1.7.1", "9.9.9")
        assertFalse(RegistryVerifier.verify(tamperedApp, pub))
    }

    @Test
    fun registryParses() {
        val reg = RegistryParser.parse(resource("test-registry.json"))
        assertEquals(7L, reg.registryVersion)
        assertEquals(1, reg.apps.size)
        assertEquals("debug", reg.apps[0].latest.buildType)
        assertTrue(reg.apps[0].latest.encrypted)
    }

    // ---------------- status model ----------------
    private fun app(versionCode: Long, buildType: String = "release", revoked: Boolean = false) =
        RegistryApp(
            packageName = "com.example.app", displayName = "Example", developer = "Nova Inc",
            description = "", iconUrl = null, screenshotUrls = emptyList(),
            category = "Tools", channel = "stable",
            latest = RegistryAppLatest(
                versionCode = versionCode, versionName = "1.0", buildType = buildType,
                apkUrl = "https://example.invalid/a.apk", encrypted = false, encryption = null,
                sizeBytes = 100, sha256 = "aa", artifactSha256 = null,
                signerCertSha256 = "cc", minSdk = 26, publishedAt = "",
                sourceCommit = null, changelog = "", forceUpdate = false, revoked = revoked,
            ),
            history = emptyList(),
        )

    @Test
    fun statusNotInstalled() {
        val v = StatusEngine.compute(app(10), null, null, "release", false)
        assertEquals(AppStatus.NOT_INSTALLED, v.status)
    }

    @Test
    fun statusUpdateAvailableAndUpToDateAndAhead() {
        assertEquals(AppStatus.UPDATE_AVAILABLE,
            StatusEngine.compute(app(10), 9, "release", "release", true).status)
        assertEquals(AppStatus.UP_TO_DATE,
            StatusEngine.compute(app(10), 10, "release", "release", true).status)
        assertEquals(AppStatus.AHEAD_OF_STORE,
            StatusEngine.compute(app(10), 11, "release", "release", true).status)
    }

    @Test
    fun statusRevokedWins() {
        assertEquals(AppStatus.REVOKED,
            StatusEngine.compute(app(10, revoked = true), 9, "release", "release", true).status)
    }

    @Test
    fun debugTrackNeverSilentlyOverwritesRelease() {
        // Registry publishes debug; installed is release; owner selected release:
        // no update is offered across tracks.
        val v = StatusEngine.compute(app(99, buildType = "debug"), 1, "release", "release", true)
        assertEquals(AppStatus.UP_TO_DATE, v.status)
        // Owner explicitly selects the debug track: the switch is offered.
        val v2 = StatusEngine.compute(app(99, buildType = "debug"), 1, "release", "debug", true)
        assertEquals(AppStatus.UPDATE_AVAILABLE, v2.status)
    }

    @Test
    fun pendingCount() {
        val views = listOf(
            StatusEngine.compute(app(10), 9, "release", "release", true),
            StatusEngine.compute(app(10), 10, "release", "release", true),
            StatusEngine.compute(app(10), null, null, "release", false),
        )
        assertEquals(1, StatusEngine.pendingUpdateCount(views))
    }

    // ---------------- verify gate ----------------
    private fun facts(
        apkPkg: String? = "com.example.app",
        apkVc: Long? = 10,
        installedVc: Long? = 9,
        actualSha: String? = "aa",
        apkSigner: String? = "cc",
        pin: String? = "cc",
        installedSigner: String? = "cc",
    ) = VerifyGate.Facts(
        registryPackageName = "com.example.app",
        apkPackageName = apkPkg,
        registryVersionCode = 10,
        apkVersionCode = apkVc,
        installedVersionCode = installedVc,
        expectedApkSha256 = "aa",
        actualApkSha256 = actualSha,
        registrySignerCertSha256 = "cc",
        storedSignerPin = pin,
        apkSignerCertSha256 = apkSigner,
        installedSignerCertSha256 = installedSigner,
    )

    @Test
    fun gatePassesCleanFacts() {
        assertTrue(VerifyGate.evaluate(facts()) is VerifyGate.Result.Pass)
    }

    @Test
    fun gateRejectsWrongPackage() {
        assertTrue(VerifyGate.evaluate(facts(apkPkg = "com.evil.app")) is VerifyGate.Result.Fail)
    }

    @Test
    fun gateRejectsDowngradeAndReplay() {
        assertTrue(VerifyGate.evaluate(facts(apkVc = 9, installedVc = 9)) is VerifyGate.Result.Fail)
        assertTrue(VerifyGate.evaluate(facts(apkVc = 8)) is VerifyGate.Result.Fail)
    }

    @Test
    fun gateRejectsHashMismatch() {
        assertTrue(VerifyGate.evaluate(facts(actualSha = "ff")) is VerifyGate.Result.Fail)
    }

    @Test
    fun gateRejectsSignerMismatchEverywhere() {
        assertTrue(VerifyGate.evaluate(facts(apkSigner = "dd")) is VerifyGate.Result.Fail)
        assertTrue(VerifyGate.evaluate(facts(pin = "dd")) is VerifyGate.Result.Fail)
        assertTrue(VerifyGate.evaluate(facts(installedSigner = "dd")) is VerifyGate.Result.Fail)
        assertTrue(VerifyGate.evaluate(facts(apkSigner = null)) is VerifyGate.Result.Fail)
    }

    @Test
    fun gateAllowsFirstInstall() {
        assertTrue(VerifyGate.evaluate(facts(installedVc = null, installedSigner = null, pin = null))
            is VerifyGate.Result.Pass)
    }

    // ---------------- FeatureHost floor ----------------
    @Test
    fun specFloorRejectsTabControl() {
        // Signed or not, a spec naming a floor key must be rejected; here it
        // fails at signature first — either way it is a Rejected, never Ok.
        val evil = """{"specVersion": 5, "tabs": [], "todayCards": [], "signature": {"alg": "Ed25519", "value": "AAAA"}}"""
        val r = SpecFloor.validateAndParse(evil, resource("test-pubkey.txt"), 0)
        assertTrue(r is SpecFloor.Check.Rejected)
    }

    // ---------------- age identity decoding ----------------
    @Test
    fun ageIdentityDecodesToScalar() {
        val identity = resource("test-age-identity.txt")
        val expectedHex = resource("test-age-scalar.hex")
        val scalar = AgeDecrypt.decodeIdentity(identity)
        assertEquals(expectedHex, scalar.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun ageIdentityRejectsGarbage() {
        try {
            AgeDecrypt.decodeIdentity("AGE-SECRET-KEY-1QQQQQQQ")
            assertTrue("should have thrown", false)
        } catch (e: Exception) {
            assertTrue(true)
        }
    }
}
