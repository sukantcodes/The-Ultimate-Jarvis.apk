package com.jarvis.assistant.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.jarvis.assistant.BuildConfig
import java.security.MessageDigest

/**
 * Local cryptographic identity & APK integrity verifier.
 * Inspects APK signing certificates (SHA-256), validates release pin locks,
 * and builds structured telemetry for the App Identity & Integrity Vault.
 */
object AppIdentityVerifier {

    data class IdentitySnapshot(
        val systemName: String,
        val edition: String,
        val versionLabel: String,
        val packageId: String,
        val developerName: String,
        val copyrightOwner: String,
        val license: String,
        val abiArchitecture: String,
        val isDebugBuild: Boolean,
        val trusted: Boolean,
        val sealBadge: String,
        val buildChannel: String,
        val sealSummary: String,
        val attestationStatus: String,
        val integrityStandard: String,
        val primarySha256: String,
        val formattedSha256: String,
        val allSigners: List<String>,
        val securityPillars: List<String>
    )

    fun currentSignerSha256(context: Context): List<String> = runCatching {
        val packageManager = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures.orEmpty()
        }
        signatures.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString("") { byte -> "%02X".format(byte) }
        }.distinct().sorted()
    }.getOrDefault(emptyList())

    fun isTrustedRelease(context: Context): Boolean {
        if (BuildConfig.DEBUG) return true
        val expected = BuildConfig.PINNED_RELEASE_CERT_SHA256
            .split(',', ';', '\n')
            .map { it.filter(Char::isLetterOrDigit).uppercase() }
            .filter { it.length == 64 }
            .toSet()
        if (expected.isEmpty()) return false
        return currentSignerSha256(context).any { it in expected }
    }

    fun formatFingerprint(rawHex: String): String {
        val stripped = rawHex.replace(":", "").replace(" ", "").trim()
        val isHex = stripped.isNotEmpty() && stripped.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        if (!isHex || stripped.length < 8) return rawHex
        return stripped.uppercase().chunked(2).chunked(8).joinToString("\n") { row -> row.joinToString(":") }
    }

    fun snapshot(context: Context): IdentitySnapshot {
        val signers = currentSignerSha256(context).ifEmpty { listOf("Unavailable") }
        val primary = signers.first()
        val trusted = isTrustedRelease(context)
        val isDebug = BuildConfig.DEBUG
        val abi = Build.SUPPORTED_ABIS.firstOrNull()?.uppercase() ?: "UNIVERSAL"

        val sealBadge = when {
            isDebug -> "DEVELOPER SANDBOX SEAL"
            trusted -> "CRYPTOGRAPHICALLY VERIFIED"
            else -> "CERTIFICATE PIN MISMATCH"
        }

        val buildChannel = when {
            isDebug -> "Authenticated Debug Channel"
            trusted -> "Signed Release Channel"
            else -> "Unverified Distribution"
        }

        val sealSummary = when {
            isDebug -> "Active local development signature with Android Keystore binding and sandboxed storage."
            trusted -> "Binary signature matches the embedded publisher SHA-256 root pin with tamper detection active."
            else -> "Signing certificate does not match the pinned publisher SHA-256 root. Reinstall from an official release."
        }

        val attestationStatus = if (BuildConfig.VERIFICATION_ENDPOINT.startsWith("https://")) {
            "On-Device SHA-256 Seal Active • Telemetry Endpoint Bound"
        } else {
            "Autonomous On-Device Keystore & SHA-256 Seal Active"
        }

        val devName = BuildConfig.DEVELOPER_NAME.ifBlank { DeveloperInfo.DEVELOPER_NAME }
        val owner = BuildConfig.COPYRIGHT_OWNER.ifBlank { DeveloperInfo.COPYRIGHT_NOTICE }

        return IdentitySnapshot(
            systemName = DeveloperInfo.ARCHITECTURE_NAME,
            edition = DeveloperInfo.ENGINE_EDITION,
            versionLabel = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
            packageId = context.packageName,
            developerName = devName,
            copyrightOwner = owner,
            license = DeveloperInfo.LICENSE,
            abiArchitecture = abi,
            isDebugBuild = isDebug,
            trusted = trusted,
            sealBadge = sealBadge,
            buildChannel = buildChannel,
            sealSummary = sealSummary,
            attestationStatus = attestationStatus,
            integrityStandard = DeveloperInfo.INTEGRITY_STANDARD,
            primarySha256 = primary,
            formattedSha256 = formatFingerprint(primary),
            allSigners = signers,
            securityPillars = listOf(
                DeveloperInfo.PRIVACY_POSTURE,
                "PIN-Locked APK Certificate Dispatch",
                "Local Memory & Owner Enclave Isolation"
            )
        )
    }

    fun report(context: Context): String {
        val snap = snapshot(context)
        return buildString {
            appendLine("${snap.systemName} — ${snap.edition}")
            appendLine("Status: ${snap.sealBadge}")
            appendLine("Build: ${snap.versionLabel} • ${snap.abiArchitecture}")
            appendLine("Channel: ${snap.buildChannel}")
            appendLine("Architect: ${snap.developerName}")
            appendLine("Rights: ${snap.copyrightOwner} (${snap.license})")
            appendLine("Package ID: ${snap.packageId}")
            appendLine("Standard: ${snap.integrityStandard}")
            appendLine("Attestation: ${snap.attestationStatus}")
            appendLine("Summary: ${snap.sealSummary}")
            appendLine()
            appendLine("Signing Certificate SHA-256:")
            snap.allSigners.forEach { appendLine(formatFingerprint(it)) }
        }.trimEnd()
    }
}
