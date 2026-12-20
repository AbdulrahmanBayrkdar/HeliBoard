// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.tools

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings

data class PasswordManagerApp(
    val id: String,
    val title: String,
    val subtitle: String,
    val packages: List<String>,
    val isInstalled: Boolean,
    val resolvedPackage: String?,
)

object PasswordManagerHelper {
    private data class Spec(
        val id: String,
        val title: String,
        val subtitle: String,
        val packages: List<String>,
    )

    private val knownManagers = listOf(
        Spec(
            id = AiSettings.PASS_MODE_BITWARDEN,
            title = "Bitwarden",
            subtitle = "Tresor öffnen",
            packages = listOf("com.x8bit.bitwarden", "com.x8bit.bitwarden.beta"),
        ),
        Spec(
            id = AiSettings.PASS_MODE_SAMSUNG_PASS,
            title = "Samsung Pass",
            subtitle = "Samsung Wallet / Pass",
            packages = listOf(
                "com.samsung.android.samsungpass",
                "com.samsung.android.spay",
                "com.samsung.android.samsungpassautofill",
            ),
        ),
        Spec(
            id = AiSettings.PASS_MODE_GOOGLE,
            title = "Google Passwörter",
            subtitle = "Google Passwortmanager",
            packages = listOf("com.google.android.gms"),
        ),
        Spec(
            id = "onepassword",
            title = "1Password",
            subtitle = "Tresor öffnen",
            packages = listOf("com.onepassword.android"),
        ),
        Spec(
            id = "proton_pass",
            title = "Proton Pass",
            subtitle = "Tresor öffnen",
            packages = listOf("proton.android.pass"),
        ),
        Spec(
            id = "keepassdx",
            title = "KeePassDX",
            subtitle = "Tresor öffnen",
            packages = listOf("com.kunzisoft.keepass.free", "com.kunzisoft.keepass.pro", "com.kunzisoft.keepass.libre"),
        ),
    )

    fun listManagers(context: Context): List<PasswordManagerApp> {
        val pm = context.packageManager
        return knownManagers.map { spec ->
            val foundPkg = spec.packages.firstOrNull { pkg ->
                runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
            }
            PasswordManagerApp(
                id = spec.id,
                title = spec.title,
                subtitle = if (foundPkg != null) spec.subtitle else "Nicht installiert",
                packages = spec.packages,
                isInstalled = foundPkg != null,
                resolvedPackage = foundPkg,
            )
        }.sortedByDescending { it.isInstalled }
    }

    fun launchManager(context: Context, managerId: String): Boolean {
        val pm = context.packageManager
        if (managerId == AiSettings.PASS_MODE_GOOGLE) {
            // Try Google Password Manager activity directly, falling back to Android Credential/Autofill settings
            val googleIntents = listOf(
                Intent().setComponent(
                    ComponentName(
                        "com.google.android.gms",
                        "com.google.android.gms.credential.manager.PasswordManagerActivity"
                    )
                ),
                Intent("com.google.android.gms.accountsettings.action.VIEW_SETTINGS")
                    .setPackage("com.google.android.gms")
                    .putExtra("extra.screenId", 500),
            )
            for (intent in googleIntents) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (runCatching { context.startActivity(intent) }.isSuccess) return true
            }
            return openAutofillSettings(context)
        }

        val spec = knownManagers.firstOrNull { it.id == managerId } ?: return false
        for (pkg in spec.packages) {
            val launchIntent = pm.getLaunchIntentForPackage(pkg)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (runCatching { context.startActivity(launchIntent) }.isSuccess) return true
            }
        }
        return false
    }

    fun openAutofillSettings(context: Context): Boolean {
        val intents = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                add(
                    Intent(AndroidSettings.ACTION_REQUEST_SET_AUTOFILL_SERVICE).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                )
            }
            add(Intent(AndroidSettings.ACTION_SETTINGS))
        }
        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }
}
