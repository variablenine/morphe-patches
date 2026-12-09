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
import com.android.tools.smali.dexlib2.iface.ClassDef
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

    /** The stand-in app: OkHttp, the two lists asked for by name, and whatever a test adds. */
    private fun app(dir: File, vararg more: ClassDef, okHttp: Set<ClassDef> = OkHttpStub.classes()): File =
        StubApk.build(dir, REDDIT, okHttp + ReadingStub.operations() + more)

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
        run(app(dir), archive, out = out)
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
        run(app(dir), archive, out = once)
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
        run(app(dir), archive, duet, out = out)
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
        val message = failure(app(dir, okHttp = without), archive)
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
        val message = failure(app(dir, okHttp = changed), archive)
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
        val message = failure(app(dir, okHttp = without), archive)
        assertTrue(message.contains("okhttp3.RequestBody.writeTo"), message)
        dir.deleteRecursively()
    }

    /** What the patch finds out about the code with which an app reads rows. */
    private fun rowCheck(apk: File): RowCheck {
        lateinit var check: RowCheck
        val reader = patch(name = "Read rows", description = "Test only", default = true) {
            execute { check = checkRows() }
        }
        run(apk, reader)
        return check
    }

    @Test
    fun `an app that reads a row the way the patch writes it is patched`() {
        val dir = tempDir()
        val out = dir.resolve("patched.apk")
        run(app(dir, ReadingStub.metadataCell()), archive, out = out)
        // The list of what is written comes out of the extension, which is part of the app by now.
        val check = rowCheck(out)
        assertEquals(emptyList(), check.problems)
        assertEquals(12, check.readings.size)
        val metadata = check.readings.single { it.kind.name == "MetadataCell" }
        assertEquals(1, metadata.readers)
        assertTrue(metadata.kind.written.containsAll(listOf("__typename", "createdAt", "statusIndicators", "trend")))
        // Nothing else of the kind is in the stand-in app, and that says nothing against it.
        assertTrue(check.readings.filter { it.kind.name != "MetadataCell" }.all { it.readers == 0 && it.lacking.isEmpty() })
        dir.deleteRecursively()
    }

    @Test
    fun `an app that insists on a field the patch does not write is refused, and the field is named`() {
        val dir = tempDir()
        val message = failure(app(dir, ReadingStub.metadataCell(alsoInsistsOn = listOf("somethingNew"))), archive)
        assertTrue(message.contains("somethingNew in a MetadataCell"), message)
        assertTrue(message.contains("was not applied"), message)
        dir.deleteRecursively()
    }

    @Test
    fun `code that reads something else by the same field names does not stand in the way`() {
        val dir = tempDir()
        val out = dir.resolve("patched.apk")
        val other = ReadingStub.metadataCell("Lstub/other;", alsoInsistsOn = listOf("somethingElse"))
        run(app(dir, ReadingStub.metadataCell(), other), archive, out = out)
        assertEquals(listOf("$HOOK_CLASS->onClientBuild"), inspect(out).callsInBuild)
        assertEquals(2, rowCheck(out).readings.single { it.kind.name == "MetadataCell" }.readers)
        dir.deleteRecursively()
    }

    @Test
    fun `a check of an argument is not taken for a field that is insisted on`() {
        val dir = tempDir()
        val out = dir.resolve("patched.apk")
        // Kotlin's code checks every argument that must not be null, by its name.
        val checksItsArguments = ReadingStub.reader(
            "Lstub/checks;",
            names = listOf("isOverflowButtonHidden", "statusIndicators"),
            insistsOn = listOf("reader"),
            report = "Lkotlin/jvm/internal/Intrinsics;" to "Ljava/lang/Object;",
        )
        run(app(dir, checksItsArguments), archive, out = out)
        assertEquals(0, rowCheck(out).readings.single { it.kind.name == "MetadataCell" }.readers)
        dir.deleteRecursively()
    }

    @Test
    fun `an app that asks for its lists under other names is refused`() {
        val dir = tempDir()
        val renamed = StubApk.build(dir, REDDIT, OkHttpStub.classes() + ReadingStub.operations("SubmittedPostsFeedSdui"))
        val message = failure(renamed, archive)
        assertTrue(message.contains("no longer asks for a list named SubmittedComments"), message)
        assertFalse(message.contains("SubmittedPostsFeedSdui"), message)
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
