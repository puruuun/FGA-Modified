package io.github.fate_grand_automata.update

import android.content.pm.PackageManager
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApkVerifierTest {
    @Test fun `FGA's own package facts that cannot be read are not reported as another package`() {
        val file = apk()
        assertEquals(VerifyFailure.InstalledUnknown, ApkVerifier(FakeInspector(installed = null)).verify(file, digest))
        assertFalse(file.exists())
    }

    @Suppress("DEPRECATION")
    @Test
    fun `Android 9 and 10 also ask for signatures so the archive certificates are collected`() {
        for (sdk in listOf(28, 29)) {
            assertEquals(
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES,
                AndroidApkInspector.archiveFlags(sdk),
            )
        }
        for (sdk in listOf(30, 31, 35, 36)) {
            assertEquals(PackageManager.GET_SIGNING_CERTIFICATES, AndroidApkInspector.archiveFlags(sdk))
        }
    }

    private val bytes = "not really an apk".toByteArray()
    private val digest = ApkVerifier.sha256(bytes)

    private fun apk(): File = Files.createTempFile("update", ".apk").toFile().apply { writeBytes(bytes) }

    @Test fun `a matching digest package newer version and signer pass and keep the file`() {
        val file = apk()
        assertNull(ApkVerifier(FakeInspector()).verify(file, digest))
        assertTrue(file.isFile)
        file.delete()
    }

    @Test fun `a digest mismatch rejects and deletes the file`() {
        val file = apk()
        assertEquals(VerifyFailure.Digest, ApkVerifier(FakeInspector()).verify(file, "00".repeat(32)))
        assertFalse(file.exists())
    }

    @Test fun `a release without a digest rejects and deletes the file`() {
        val file = apk()
        assertEquals(VerifyFailure.Digest, ApkVerifier(FakeInspector()).verify(file, null))
        assertFalse(file.exists())
    }

    @Test fun `another package name rejects and deletes the file`() {
        val file = apk()
        val inspector =
            FakeInspector(archive = PackageFacts("io.github.fate_grand_automata", 3108, setOf(FakeInspector.SIGNER)))
        assertEquals(VerifyFailure.Package, ApkVerifier(inspector).verify(file, digest))
        assertFalse(file.exists())
    }

    @Test fun `an archive the package manager cannot parse rejects and deletes the file`() {
        val file = apk()
        assertEquals(VerifyFailure.Unreadable, ApkVerifier(FakeInspector(archive = null)).verify(file, digest))
        assertFalse(file.exists())
    }

    @Test fun `a version code that is not higher rejects and deletes the file`() {
        for (code in listOf(3107L, 3000L)) {
            val file = apk()
            val inspector =
                FakeInspector(archive = PackageFacts(FakeInspector.PACKAGE, code, setOf(FakeInspector.SIGNER)))
            assertEquals(VerifyFailure.VersionCode, ApkVerifier(inspector).verify(file, digest))
            assertFalse(file.exists())
        }
    }

    @Test fun `a different signer rejects and deletes the file`() {
        for (signers in listOf(setOf("22".repeat(32)), emptySet(), setOf(FakeInspector.SIGNER, "22".repeat(32)))) {
            val file = apk()
            val inspector = FakeInspector(archive = PackageFacts(FakeInspector.PACKAGE, 3108, signers))
            assertEquals(VerifyFailure.Signer, ApkVerifier(inspector).verify(file, digest))
            assertFalse(file.exists())
        }
    }

    @Test fun `a missing file is reported`() {
        assertEquals(VerifyFailure.Missing, ApkVerifier(FakeInspector()).verify(File("does-not-exist.apk"), digest))
    }
}
