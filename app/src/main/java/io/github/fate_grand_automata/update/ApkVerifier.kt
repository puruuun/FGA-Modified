package io.github.fate_grand_automata.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

data class PackageFacts(val packageName: String, val versionCode: Long, val signers: Set<String>)

interface ApkInspector {
    fun installed(): PackageFacts?
    fun archive(file: File): PackageFacts?
}

enum class VerifyFailure {
    Missing,
    Digest,
    Package,
    Unreadable,
    InstalledUnknown,
    VersionCode,
    Signer,
}

class ApkVerifier(private val inspector: ApkInspector) {
    fun verify(file: File, sha256: String?): VerifyFailure? {
        val failure = check(file, sha256)
        if (failure != null) file.delete()
        return failure
    }

    private fun check(file: File, sha256: String?): VerifyFailure? {
        if (!file.isFile) return VerifyFailure.Missing
        if (sha256 == null || sha256(file) != sha256) return VerifyFailure.Digest
        val installed = inspector.installed() ?: return VerifyFailure.InstalledUnknown
        val archive = inspector.archive(file) ?: return VerifyFailure.Unreadable
        if (archive.packageName != installed.packageName) return VerifyFailure.Package
        if (archive.versionCode <= installed.versionCode) return VerifyFailure.VersionCode
        if (archive.signers.isEmpty() || archive.signers != installed.signers) return VerifyFailure.Signer
        return null
    }

    companion object {
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

@RequiresApi(Build.VERSION_CODES.P)
class AndroidApkInspector(private val context: Context, private val sdk: Int = Build.VERSION.SDK_INT) : ApkInspector {
    override fun installed(): PackageFacts? = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        facts(info)
    }.getOrNull()

    override fun archive(file: File): PackageFacts? = runCatching {
        context.packageManager.getPackageArchiveInfo(file.absolutePath, archiveFlags(sdk))?.let(::facts)
    }.getOrNull()

    private fun facts(info: PackageInfo): PackageFacts? {
        val signing = info.signingInfo ?: return null
        val signers = signing.apkContentsSigners.orEmpty().map { ApkVerifier.sha256(it.toByteArray()) }.toSet()
        return PackageFacts(info.packageName, PackageInfoCompat.getLongVersionCode(info), signers)
    }

    companion object {
        @Suppress("DEPRECATION")
        fun archiveFlags(sdk: Int): Int = if (sdk < Build.VERSION_CODES.R) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNING_CERTIFICATES
        }
    }
}
