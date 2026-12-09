package app.variablenine.patches.archive

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.loadPatchesFromJar
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.variablenine.patches.duet.StubApk
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

private const val REDDIT = "com.reddit.frontpage"
private const val BUILDER = "Lokhttp3/OkHttpClient\$Builder;"
private const val HOOK_CLASS = "Lapp/variablenine/archive/net/ClientHook;"
private const val PROVIDER = "app.variablenine.archive.ArchiveProvider"

/** What the tests read back out of a patched app. */
private class Facts(
    /** The methods called by build(), in order, as "Lclass;->name". */
    val callsInBuild: List<String>,
    val hasExtension: Boolean,
    val authorities: List<String>,
    val providerExported: String?,
    val duetProviders: Int,
)

/**
 * Applies the bundle, exactly as it is released, to a stand-in app that contains OkHttp
 * as far as its classes and method signatures go, and checks what comes out.
 *
 * That the patch fits the real Reddit app is a different question, answered by
 * [ProfileArchiveRealAppTest] for whoever has the app file (see docs/MAINTENANCE.md).
 */
class ProfileArchivePatchTest {

    private val bundle = File(System.getProperty("duet.bundle"))

    private val patches: Set<Patch> by lazy { loadPatchesFromJar(setOf(bundle)) }

    private val archive: Patch get() = patches.single { it.name == "Profile archive" }

    private fun run(apk: File, vararg selected: Patch, out: File? = null) {
        val work = createTempDirectory("archive-patcher").toFile()
        try {
            Patcher(PatcherConfig(apkFile = apk, temporaryFilesPath = work)).use { patcher ->
                patcher += selected.toSet()
                runBlocking {
                    patcher().collect { result -> result.exception?.let { throw it } }
                }
                out?.let { patcher.writeApk(it) }
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun failure(apk: File, vararg selected: Patch): String {
        try {
            run(apk, *selected)
        } catch (e: Exception) {
            return generateSequence<Throwable>(e) { it.cause }.mapNotNull { it.message }.joinToString(" | ")
        }
        fail("the patch was applied to an app it must refuse")
    }

    private fun inspect(apk: File): Facts {
        lateinit var facts: Facts
        val reader = patch(name = "Read back", description = "Test only", default = true) {
            execute {
                val build = classDefBy(BUILDER).methods.single { it.name == "build" && it.parameterTypes.isEmpty() }
                val calls = build.implementation!!.instructions
                    .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
                    .map { "${it.definingClass}->${it.name}" }
                resourceXml("AndroidManifest.xml").use { manifest ->
                    val providers = manifest.root.children("application").single().children("provider")
                    val ours = providers.filter { it.attribute("android:name") == PROVIDER }
                    facts = Facts(
                        callsInBuild = calls,
                        hasExtension = classDefByOrNull(HOOK_CLASS) != null &&
                            classDefByOrNull("Lapp/variablenine/archive/net/ArchiveInterceptor;") != null &&
                            classDefByOrNull("Lapp/variablenine/archive/ArchiveProvider;") != null,
                        authorities = ours.mapNotNull { it.attribute("android:authorities") },
                        providerExported = ours.firstOrNull()?.attribute("android:exported"),
                        duetProviders = providers.count { it.attribute("android:name") == "app.variablenine.nudge.NudgeProvider" },
                    )
                }
            }
        }
        run(apk, reader)
        return facts
    }

    private fun tempDir() = createTempDirectory("archive-test").toFile()

    @Test
    fun `the bundle offers the patch for Reddit, switched off until someone chooses it`() {
        assertEquals(3, patches.size)
        val patch = archive
        // It sends the names of the profiles a person opens to a third party. That is theirs to decide.
        assertFalse(patch.default)
        assertTrue(patch.description!!.contains("arctic-shift.photon-reddit.com"))
        val compatibility = patch.compatibility!!.single()
        assertEquals(REDDIT, compatibility.packageName)
        // Morphe Manager matches this exact name against the changelog.
        assertEquals("Reddit", compatibility.name)
        assertTrue(compatibility.targets.all { it.version == null })
    }

    @Test
    fun `the client builder calls the hook first, and the app gains the extension and the provider`() {
        val dir = tempDir()
        val out = dir.resolve("patched.apk")
        run(StubApk.build(dir, REDDIT, OkHttpStub.classes()), archive, out = out)
        val facts = inspect(out)
        assertEquals(listOf("$HOOK_CLASS->onClientBuild"), facts.callsInBuild)
        assertTrue(facts.hasExtension, "extension classes merged into the app")
        assertEquals(listOf("$REDDIT.profilearchive"), facts.authorities)
        assertEquals("false", facts.providerExported)
        dir.deleteRecursively()
    }

    @Test
    fun `patching an already patched app adds nothing twice`() {
        val dir = tempDir()
        val once = dir.resolve("once.apk")
        run(StubApk.build(dir, REDDIT, OkHttpStub.classes()), archive, out = once)
        val twice = dir.resolve("twice.apk")
        run(once, archive, out = twice)
        val facts = inspect(twice)
        assertEquals(listOf("$HOOK_CLASS->onClientBuild"), facts.callsInBuild)
        assertEquals(listOf("$REDDIT.profilearchive"), facts.authorities)
        dir.deleteRecursively()
    }

    @Test
    fun `it goes together with Duet reminders`() {
        val dir = tempDir()
        val out = dir.resolve("both.apk")
        val duet = patches.single { p -> p.name == "Duet reminders" && p.compatibility!!.any { it.packageName == REDDIT } }
        run(StubApk.build(dir, REDDIT, OkHttpStub.classes()), archive, duet, out = out)
        val facts = inspect(out)
        assertEquals(listOf("$HOOK_CLASS->onClientBuild"), facts.callsInBuild)
        assertEquals(listOf("$REDDIT.profilearchive"), facts.authorities)
        assertEquals(1, facts.duetProviders)
        dir.deleteRecursively()
    }

    @Test
    fun `an app without OkHttp is refused with a reason`() {
        val dir = tempDir()
        val message = failure(StubApk.build(dir, REDDIT), archive)
        assertTrue(message.contains("OkHttp"), message)
        dir.deleteRecursively()
    }

    @Test
    fun `an app whose OkHttp lacks a method the extension calls is refused, and the method is named`() {
        val dir = tempDir()
        val without = OkHttpStub.classes { owner, name, flags ->
            if (owner == "Lokhttp3/ResponseBody;" && name == "string") null else flags
        }
        val message = failure(StubApk.build(dir, REDDIT, without), archive)
        assertTrue(message.contains("okhttp3.ResponseBody.string"), message)
        assertTrue(message.contains("was not applied"), message)
        dir.deleteRecursively()
    }

    @Test
    fun `a method that exists but has to be called differently is refused too`() {
        val dir = tempDir()
        // The method the extension makes answers with, no longer static.
        val changed = OkHttpStub.classes { owner, name, flags ->
            if (owner == "Lokhttp3/ResponseBody;" && name == "create") flags and AccessFlags.STATIC.value.inv() else flags
        }
        val message = failure(StubApk.build(dir, REDDIT, changed), archive)
        assertTrue(message.contains("okhttp3.ResponseBody.create"), message)
        assertTrue(message.contains("not static"), message)
        dir.deleteRecursively()
    }

    @Test
    fun `what the extension looks up by name while running is checked as well`() {
        val dir = tempDir()
        val without = OkHttpStub.classes { owner, name, flags ->
            if (owner == "Lokhttp3/RequestBody;" && name == "writeTo") null else flags
        }
        val message = failure(StubApk.build(dir, REDDIT, without), archive)
        assertTrue(message.contains("okhttp3.RequestBody.writeTo"), message)
        dir.deleteRecursively()
    }

    @Test
    fun `the stand-in OkHttp is the real one as far as names go`() {
        val classes = OkHttpStub.classes().associateBy { it.type }
        assertNotNull(classes[BUILDER])
        assertTrue(classes.size > 50, "only ${classes.size} classes")
        val chain = classes["Lokhttp3/Interceptor\$Chain;"]!!
        assertTrue(AccessFlags.INTERFACE.isSet(chain.accessFlags))
        assertTrue(chain.methods.any { it.name == "proceed" && it.implementation == null })
    }
}
