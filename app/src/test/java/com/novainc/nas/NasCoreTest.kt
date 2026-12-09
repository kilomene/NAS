package com.novainc.nas

import com.novainc.nas.core.AgeDecrypt
import com.novainc.nas.core.AppStatus
import com.novainc.nas.core.StatusEngine
import com.novainc.nas.core.VerifyGate
import com.novainc.nas.store.RegistryApp
import com.novainc.nas.store.RegistryAppLatest
import com.novainc.nas.store.Store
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
    // reference implementation, cross-language canonicalization proof) --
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
    fun pillSettlesAfterACompletedUpdate() {
        // The owner's repeat report: an update completes and the UPDATE
        // button must be gone. Equal codes on the selected track settle
        // to UP_TO_DATE with an OPEN pill, never UPDATE, and a phone that
        // is ahead of the store gets OPEN too.
        val settled = StatusEngine.compute(app(10), 10, "release", "release", true)
        assertEquals(AppStatus.UP_TO_DATE, settled.status)
        assertEquals(0, StatusEngine.pendingUpdateCount(listOf(settled)))
        assertEquals(com.novainc.nas.ui.PillAction.OPEN,
            com.novainc.nas.ui.pillActionFor(settled, false))
        val ahead = StatusEngine.compute(app(10), 11, "release", "release", true)
        assertEquals(com.novainc.nas.ui.PillAction.OPEN,
            com.novainc.nas.ui.pillActionFor(ahead, false))
        val pending = StatusEngine.compute(app(10), 9, "release", "release", true)
        assertEquals(com.novainc.nas.ui.PillAction.UPDATE,
            com.novainc.nas.ui.pillActionFor(pending, false))
    }

    @Test
    fun findBuildResolvesLatestTracksAndHistory() {
        val histBuild = build(5, "debug")
        val withHistory = appWithTracks(10, 9).copy(history = listOf(
            com.novainc.nas.store.RegistryHistoryEntry(5, "0.9", "", "old notes", histBuild),
            com.novainc.nas.store.RegistryHistoryEntry(4, "0.8", "", "older", null),
        ))
        assertEquals(10L, withHistory.findBuild(10)?.versionCode)
        assertEquals(9L, withHistory.findBuild(9)?.versionCode)
        assertEquals(5L, withHistory.findBuild(5)?.versionCode)
        assertEquals(null, withHistory.findBuild(4))
        assertEquals(null, withHistory.findBuild(77))
    }

    @Test
    fun historyParsesFullBuildWhenPresent() {
        val json = """{"registryVersion": 3, "apps": [{"packageName": "com.example.app", "displayName": "Example",
          "latest": {"versionCode": 10, "versionName": "1.0", "buildType": "release", "apkUrl": "https://example.invalid/a.apk", "sizeBytes": 100, "sha256": "aa", "signerCertSha256": "cc"},
          "history": [
            {"versionCode": 9, "versionName": "0.9", "publishedAt": "2026-01-01", "changelog": "old", "buildType": "release", "apkUrl": "https://example.invalid/old.apk", "sizeBytes": 90, "sha256": "bb", "signerCertSha256": "cc"},
            {"versionCode": 8, "versionName": "0.8", "publishedAt": "2025-12-01", "changelog": "older"}
          ]}]}"""
        val reg = RegistryParser.parse(json)
        val h = reg.apps[0].history
        assertEquals(2, h.size)
        assertEquals("https://example.invalid/old.apk", h[0].build?.apkUrl)
        assertEquals(null, h[1].build)
    }

    @Test
    fun digestPairsSuccessWithItsFlowInsideTheWeek() {
        val now = 1_800_000_000_000L
        val reg = com.novainc.nas.store.Registry(3, "", "test", listOf(app(10)), "")
        val events = listOf(
            Store.LogEvent(now - 3_600_000, "install", "com.example.app", "Installed successfully"),
            Store.LogEvent(now - 3_700_000, "check", "com.example.app", "Update flow started for 1.0 (10), release track", 9, 10),
            Store.LogEvent(now - 9L * 24 * 3600 * 1000, "install", "com.example.app", "Installed successfully"),
        )
        val digest = com.novainc.nas.core.DigestBuilder.build(events, reg, now)
        assertEquals(1, digest.size)
        assertEquals("Example", digest[0].displayName)
        assertEquals("1.0", digest[0].versionName)
    }

    @Test
    fun backupRoundTripPreservesChoicesAndRejectsForeignFiles() {
        val settings = Store.Settings()
        settings.theme = "dark"; settings.wifiOnly = false
        settings.perAppTrack["com.example.app"] = "debug"
        settings.lastRegistryVersion = 44
        val encoded = com.novainc.nas.core.BackupCodec.encode(
            settings, setOf("com.example.app"), mapOf("com.example.app" to "cc"), 123L)
        val back = com.novainc.nas.core.BackupCodec.decode(encoded)!!
        assertEquals("dark", back.settings.theme)
        assertEquals(false, back.settings.wifiOnly)
        assertEquals("debug", back.settings.perAppTrack["com.example.app"])
        assertEquals(0L, back.settings.lastRegistryVersion)
        assertEquals(setOf("com.example.app"), back.managed)
        assertEquals("cc", back.pins["com.example.app"])
        assertEquals(null, com.novainc.nas.core.BackupCodec.decode("""{"kind": "something-else"}"""))
        assertEquals(null, com.novainc.nas.core.BackupCodec.decode("not json"))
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

    private fun build(versionCode: Long, buildType: String) = RegistryAppLatest(
        versionCode = versionCode, versionName = "1.0", buildType = buildType,
        apkUrl = "https://example.invalid/$buildType.apk", encrypted = false, encryption = null,
        sizeBytes = 100, sha256 = "aa", artifactSha256 = null,
        signerCertSha256 = "cc", minSdk = 26, publishedAt = "",
        sourceCommit = null, changelog = "", forceUpdate = false, revoked = false,
    )

    private fun appWithTracks(releaseCode: Long?, debugCode: Long?) : RegistryApp {
        val tracks = mutableMapOf<String, RegistryAppLatest>()
        if (releaseCode != null) tracks["release"] = build(releaseCode, "release")
        if (debugCode != null) tracks["debug"] = build(debugCode, "debug")
        val latest = tracks["release"] ?: tracks["debug"]!!
        return RegistryApp(
            packageName = "com.example.app", displayName = "Example", developer = "Nova Inc",
            description = "", iconUrl = null, screenshotUrls = emptyList(),
            category = "Tools", channel = "stable",
            latest = latest, history = emptyList(), tracks = tracks,
        )
    }

    @Test
    fun bothTracksInStoreSelectionPicksTheRightBuild() {
        // The store carries release 10 and debug 12 at the same time.
        val both = appWithTracks(releaseCode = 10, debugCode = 12)
        // Owner on release 10 with release selected: up to date.
        val vRel = StatusEngine.compute(both, 10, "release", "release", true)
        assertEquals(AppStatus.UP_TO_DATE, vRel.status)
        assertEquals(10L, vRel.build?.versionCode)
        // Owner selects debug: the switch to the debug build is offered,
        // and the offered build is the debug one, code 12.
        val vDbg = StatusEngine.compute(both, 10, "release", "debug", true)
        assertEquals(AppStatus.UPDATE_AVAILABLE, vDbg.status)
        assertEquals(12L, vDbg.build?.versionCode)
        assertEquals("debug", vDbg.build?.buildType)
        // Owner on debug 12 with debug selected: up to date on that track
        // even though its code is above the release track's.
        val vDbg2 = StatusEngine.compute(both, 12, "debug", "debug", true)
        assertEquals(AppStatus.UP_TO_DATE, vDbg2.status)
    }

    @Test
    fun switchToLowerCodedTrackIsBlockedNotOffered() {
        val both = appWithTracks(releaseCode = 10, debugCode = 12)
        // Installed debug 12, owner selects release 10: Android refuses
        // downgrades, so the state says so instead of offering the install.
        val v = StatusEngine.compute(both, 12, "debug", "release", true)
        assertEquals(AppStatus.DOWNGRADE_BLOCKED, v.status)
        assertEquals(0, StatusEngine.pendingUpdateCount(listOf(v)))
    }

    @Test
    fun unpublishedTrackOffersNothing() {
        val debugOnly = appWithTracks(releaseCode = null, debugCode = 7)
        val v = StatusEngine.compute(debugOnly, 5, "release", "release", true)
        assertEquals(AppStatus.UP_TO_DATE, v.status)
        assertEquals(null, v.build)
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

    // ---------------- FeatureHost grammar v2 ----------------
    @Test
    fun specRejectsUnsignedSpec() {
        // An unsigned or badly signed spec never parses, whatever it names.
        val evil = """{"specVersion": 5, "tabs": [], "todayCards": [], "signature": {"alg": "Ed25519", "value": "AAAA"}}"""
        val r = SpecFloor.validateAndParse(evil, resource("test-pubkey.txt"), 0)
        assertTrue(r is SpecFloor.Check.Rejected)
    }

    @Test
    fun defaultSpecCarriesEveryScreen() {
        val spec = SpecFloor.defaultSpec()
        assertEquals(listOf("today", "apps", "updates", "search"), spec.tabs.map { it.id })
        for (screen in listOf("today", "apps", "appPage", "updates", "search", "settings", "log", "history")) {
            assertTrue("screen $screen missing blocks", spec.screen(screen).isNotEmpty())
        }
        val updatesTab = spec.tabs.first { it.id == "updates" }
        assertEquals("pendingUpdates", updatesTab.badge)
    }

    @Test
    fun progressTextMaths() {
        assertEquals(0, com.novainc.nas.core.ProgressText.percent(0, 100))
        assertEquals(50, com.novainc.nas.core.ProgressText.percent(50, 100))
        assertEquals(100, com.novainc.nas.core.ProgressText.percent(150, 100))
        assertEquals(0, com.novainc.nas.core.ProgressText.percent(10, 0))
        assertEquals(50L, com.novainc.nas.core.ProgressText.etaSeconds(50, 100, 1.0))
        assertEquals(null, com.novainc.nas.core.ProgressText.etaSeconds(100, 100, 1.0))
        assertEquals(null, com.novainc.nas.core.ProgressText.etaSeconds(10, 100, 0.0))
        assertEquals("almost done", com.novainc.nas.core.ProgressText.etaLabel(3))
        assertEquals("about 30 sec left", com.novainc.nas.core.ProgressText.etaLabel(30))
        assertEquals("about 2 min left", com.novainc.nas.core.ProgressText.etaLabel(61))
        assertEquals("500 B", com.novainc.nas.core.ProgressText.sizeLabel(500))
        assertEquals("2.0 MB", com.novainc.nas.core.ProgressText.sizeLabel(2_000_000))
    }

    @Test
    fun downloadControlFlags() {
        com.novainc.nas.core.DownloadControl.clear("com.example.a")
        assertTrue(!com.novainc.nas.core.DownloadControl.isCancelled("com.example.a"))
        com.novainc.nas.core.DownloadControl.cancel("com.example.a")
        assertTrue(com.novainc.nas.core.DownloadControl.isCancelled("com.example.a"))
        com.novainc.nas.core.DownloadControl.clear("com.example.a")
        assertTrue(!com.novainc.nas.core.DownloadControl.isCancelled("com.example.a"))
    }

    @Test
    fun guardianPlanRestartsOnlyWhenEnabledAndNotStopped() {
        assertTrue(com.novainc.nas.core.GuardianPlan.shouldRestart(enabled = true, stopRequested = false))
        assertTrue(!com.novainc.nas.core.GuardianPlan.shouldRestart(enabled = false, stopRequested = false))
        assertTrue(!com.novainc.nas.core.GuardianPlan.shouldRestart(enabled = true, stopRequested = true))
        assertTrue(com.novainc.nas.core.GuardianPlan.shouldRun(enabled = true))
        assertTrue(!com.novainc.nas.core.GuardianPlan.shouldRun(enabled = false))
    }

    @Test
    fun defaultSpecSettingsCarriesBackgroundGroup() {
        val spec = SpecFloor.defaultSpec()
        assertTrue(spec.screen("settings").any { it.type == "backgroundGroup" })
    }

    @Test
    fun specV2ParsesTabsAndScreens() {
        val doc = """{"specVersion": 9, "tabs": [{"id": "today", "label": "Home", "icon": "today", "screen": "today"}], "screens": {"today": [{"type": "largeTitle", "title": "Home"}]}}"""
        val spec = SpecFloor.parseUnchecked(doc)
        assertEquals(9L, spec.specVersion)
        assertEquals("Home", spec.tabs[0].label)
        assertEquals("largeTitle", spec.screen("today")[0].type)
        // A screen the spec does not redefine falls back to the default.
        assertTrue(spec.screen("settings").isNotEmpty())
    }

    @Test
    fun specRejectsUnknownBlockAndAction() {
        try {
            SpecFloor.parseUnchecked("""{"specVersion": 1, "screens": {"today": [{"type": "teleporter"}]}}""")
            assertTrue("unknown block should have thrown", false)
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("unknown block"))
        }
        try {
            SpecFloor.parseUnchecked("""{"specVersion": 1, "screens": {"today": [{"type": "largeTitle", "avatarAction": "selfDestruct"}]}}""")
            assertTrue("unknown action should have thrown", false)
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("unknown action"))
        }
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

    // ---------------- age streaming decryption (NAS 2.5) ----------------
    // Builds a real age v1 file in the test (X25519 stanza, wrapped
    // file key, chunked payload over four chunks) and proves the
    // streaming path and the in memory path both recover the bytes.
    // The streaming path exists because the in memory one died with
    // an OutOfMemoryError on a 187 MB build in the field.
    @Test
    fun ageStreamingDecryptRoundTripsAcrossChunks() {
        val identity = resource("test-age-identity.txt")
        val scalarHex = resource("test-age-scalar.hex")
        val scalar = ByteArray(scalarHex.length / 2) {
            scalarHex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }
        val recipientPub = org.bouncycastle.crypto.params.X25519PrivateKeyParameters(scalar, 0)
            .generatePublicKey().encoded
        val ephScalar = ByteArray(32) { (it + 41).toByte() }
        val ephPriv = org.bouncycastle.crypto.params.X25519PrivateKeyParameters(ephScalar, 0)
        val ephShare = ephPriv.generatePublicKey().encoded
        val agreement = org.bouncycastle.crypto.agreement.X25519Agreement()
        agreement.init(ephPriv)
        val shared = ByteArray(agreement.agreementSize)
        agreement.calculateAgreement(
            org.bouncycastle.crypto.params.X25519PublicKeyParameters(recipientPub, 0), shared, 0)
        fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
            val gen = org.bouncycastle.crypto.generators.HKDFBytesGenerator(
                org.bouncycastle.crypto.digests.SHA256Digest())
            gen.init(org.bouncycastle.crypto.params.HKDFParameters(
                ikm, salt, info.toByteArray(Charsets.US_ASCII)))
            val out = ByteArray(32)
            gen.generateBytes(out, 0, 32)
            return out
        }
        fun chacha(key: ByteArray, nonce: ByteArray, data: ByteArray, encrypt: Boolean): ByteArray {
            val cipher = org.bouncycastle.crypto.modes.ChaCha20Poly1305()
            cipher.init(encrypt, org.bouncycastle.crypto.params.AEADParameters(
                org.bouncycastle.crypto.params.KeyParameter(key), 128, nonce))
            val out = ByteArray(cipher.getOutputSize(data.size))
            var len = cipher.processBytes(data, 0, data.size, out, 0)
            len += cipher.doFinal(out, len)
            return out.copyOf(len)
        }
        fun b64(data: ByteArray): String =
            java.util.Base64.getEncoder().withoutPadding().encodeToString(data)
        val fileKey = ByteArray(16) { (it * 7 + 3).toByte() }
        val wrapKey = hkdf(shared, ephShare + recipientPub, "age-encryption.org/v1/X25519")
        val wrapped = chacha(wrapKey, ByteArray(12), fileKey, true)
        val header = "age-encryption.org/v1\n-> X25519 ${b64(ephShare)}\n${b64(wrapped)}\n--- ${b64(ByteArray(22))}\n"
        // The real format: a 16 byte salt opens the payload and the
        // payload key is HKDF bound to it. The first version of this
        // test omitted the salt, mirroring the bug it should have
        // caught, which is why CI was green while the field failed.
        val salt = ByteArray(16) { (it * 13 + 7).toByte() }
        val payloadKey = hkdf(fileKey, salt, "payload")
        val plain = ByteArray(200_000) { (it % 251).toByte() }
        val payloadOut = java.io.ByteArrayOutputStream()
        var offset = 0
        var counter = 0L
        while (offset < plain.size) {
            val remaining = plain.size - offset
            val isLast = remaining <= 64 * 1024
            val take = if (isLast) remaining else 64 * 1024
            val nonce = ByteArray(12)
            for (j in 0..7) nonce[10 - j] = (counter ushr (8 * j)).toByte()
            nonce[11] = if (isLast) 1 else 0
            payloadOut.write(chacha(payloadKey, nonce, plain.copyOfRange(offset, offset + take), true))
            offset += take
            counter++
            if (isLast) break
        }
        val encryptedBytes = header.toByteArray(Charsets.US_ASCII) + salt + payloadOut.toByteArray()
        assertTrue(plain.contentEquals(AgeDecrypt.decrypt(encryptedBytes, identity)))
        val inFile = java.io.File.createTempFile("age-in", ".age")
        val outFile = java.io.File.createTempFile("age-out", ".bin")
        try {
            inFile.writeBytes(encryptedBytes)
            AgeDecrypt.decryptToFile(inFile, identity, outFile)
            assertTrue(plain.contentEquals(outFile.readBytes()))
        } finally {
            inFile.delete()
            outFile.delete()
        }
    }

    // The ground truth test: test-age-file.age.b64 holds a file
    // produced by the reference age CLI itself, encrypting 70,000
    // pattern bytes to the fixture identity (base64 wrapped only
    // because the file is binary). If the implementation ever
    // drifts from the real format again, this test fails where the
    // synthetic round trip above cannot see it. (Added NAS 2.6
    // after the field failure of 2026-12-09: the payload salt
    // binding was missing and no real age file had ever decrypted.)
    @Test
    fun ageDecryptsReferenceCliFixture() {
        val identity = resource("test-age-identity.txt")
        val b64Text = resource("test-age-file.age.b64").replace("\n", "").replace("\r", "")
        val encrypted = java.util.Base64.getDecoder().decode(b64Text)
        val expected = ByteArray(70_000) { (it % 251).toByte() }
        assertTrue(expected.contentEquals(AgeDecrypt.decrypt(encrypted, identity)))
        val inFile = java.io.File.createTempFile("age-cli-in", ".age")
        val outFile = java.io.File.createTempFile("age-cli-out", ".bin")
        try {
            inFile.writeBytes(encrypted)
            AgeDecrypt.decryptToFile(inFile, identity, outFile)
            assertTrue(expected.contentEquals(outFile.readBytes()))
        } finally {
            inFile.delete()
            outFile.delete()
        }
    }
}
