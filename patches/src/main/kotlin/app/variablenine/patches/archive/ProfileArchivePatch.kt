package app.variablenine.patches.archive

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstructionOrNull
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val DESCRIPTION =
    "Fills the Posts and Comments tabs of a profile from the Arctic Shift archive: what the " +
        "person keeps off their profile is shown, and so are removed and deleted posts and " +
        "comments, each marked with what happened to it as far as that can be known. Every " +
        "profile you look at, except your own, is looked up at arctic-shift.photon-reddit.com, " +
        "a service not run by Reddit or by the authors of this patch: with every page of those " +
        "tabs it is sent the profile's name, and it sees your network address. Not selected by " +
        "default for that reason."

internal const val EXTENSION = "extensions/profilearchive.mpe"

private const val BUILDER = "Lokhttp3/OkHttpClient\$Builder;"
private const val HOOK_CLASS = "Lapp/variablenine/archive/net/ClientHook;"
private const val HOOK = "$HOOK_CLASS->onClientBuild($BUILDER)V"

private const val PROVIDER_CLASS = "app.variablenine.archive.ArchiveProvider"

/** Built from the package name, for the reasons given at the Duet reminders provider. */
internal const val AUTHORITY_SUFFIX = ".profilearchive"

// Unlike the Duet reminders patches, this one changes code of the app: one instruction
// is added to OkHttp's client builder. OkHttp keeps its class and method names inside
// Reddit, so nothing here is matched by shape and no fingerprint can go stale. What can
// change is OkHttp itself, and the way the app reads the lists this patch adds rows to.
// Both are checked while patching (OkHttpCheck.kt, RowCheck.kt), before anything is
// changed, so that an app that would crash or show errors is never produced.

@Suppress("unused")
val profileArchivePatch = patch(
    name = "Profile archive",
    description = DESCRIPTION,
    default = false,
) {
    compatibleWith(Compatibility(name = "Reddit", packageName = "com.reddit.frontpage"))

    extendWith(EXTENSION)

    execute {
        val builder = mutableClassDefByOrNull(BUILDER)
            ?: throw PatchException("This app does not contain the OkHttp network library under its own name")
        val build = builder.methods.firstOrNull { method ->
            method.name == "build" && method.parameterTypes.isEmpty() && method.returnType == "Lokhttp3/OkHttpClient;"
        } ?: throw PatchException("OkHttpClient.Builder has no build() method in this app")
        if (build.implementation == null) throw PatchException("OkHttpClient.Builder.build() has no code in this app")

        // Before a single line is changed: does the app's OkHttp have everything the extension calls?
        val missing = missingFromTheApp()
        if (missing.isNotEmpty()) {
            throw PatchException(
                "The OkHttp inside this version of Reddit differs from the one this patch was written " +
                    "for, so the patch was not applied. It needs an update. Not found: " + missing.joinToString("; "),
            )
        }

        // And does the app read a row the way this patch writes one? (RowCheck.kt)
        val rows = checkRows()
        if (rows.problems.isNotEmpty()) {
            throw PatchException(
                "This version of Reddit loads a profile's posts and comments differently from the versions " +
                    "this patch was written for, so the patch was not applied. It needs an update. In this " +
                    "app: " + rows.problems.joinToString("; "),
            )
        }

        // Every client the app builds passes through here and gets the interceptor.
        // Applying the patch twice must not add the call twice.
        val first = (build.getInstructionOrNull(0) as? ReferenceInstruction)?.reference
        val hooked = first is MethodReference && first.definingClass == HOOK_CLASS
        if (!hooked) build.addInstruction(0, "invoke-static { p0 }, $HOOK")

        // A provider, for no other reason than that Android hands it the app's context
        // at start-up. Without a context no message can be shown on screen.
        resourceXml("AndroidManifest.xml").use { manifest ->
            val root = manifest.root
            val packageName = root.attribute("package")?.takeIf { it.isNotBlank() }
                ?: throw PatchException("The app manifest declares no package name")
            val application = root.children("application").firstOrNull()
                ?: throw PatchException("The app manifest has no <application> element")
            if (application.children("provider").none { it.attribute("android:name") == PROVIDER_CLASS }) {
                application.appendChild("provider") {
                    setAttribute("android:name", PROVIDER_CLASS)
                    setAttribute("android:authorities", packageName + AUTHORITY_SUFFIX)
                    setAttribute("android:exported", "false")
                }
            }
        }
    }
}
