package app.variablenine.patches.archive

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference

/**
 * The parts of the Reddit app's own code that the patch looks at before it changes
 * anything, for the stand-in app: classes of the same form, with made-up names, as the
 * app's are after its build has renamed them.
 */
internal object ReadingStub {

    private const val JSON_READER = "Lstub/a;"
    private const val STATIC = 0x0008 // AccessFlags.STATIC
    private val PUBLIC_STATIC = AccessFlags.PUBLIC.value or STATIC

    /** The names under which the app asks for the two lists, each mentioned by one class. */
    fun operations(vararg names: String = arrayOf("SubmittedPostsFeedSdui", "SubmittedComments")): Set<ClassDef> =
        names.mapIndexed { i, name ->
            classDef(
                "Lstub/op$i;",
                method("name", emptyList(), 1, listOf(constString(0, name), ImmutableInstruction10x(Opcode.RETURN_VOID))),
            )
        }.toSet()

    /**
     * Code that reads one kind of object.
     *
     * @param names     every field it knows
     * @param insistsOn the fields it reports as missing
     * @param report    the method the missing field is reported to, as class and parameter type
     */
    fun reader(
        type: String,
        names: List<String>,
        insistsOn: List<String>,
        report: Pair<String, String> = "Lstub/b;" to JSON_READER,
    ): ClassDef {
        val initialiser = names.map { constString(0, it) } + ImmutableInstruction10x(Opcode.RETURN_VOID)
        // One register to work with (v0), then the reader the method is handed (v1).
        val read = insistsOn.flatMap { name ->
            listOf(
                constString(0, name),
                ImmutableInstruction35c(
                    Opcode.INVOKE_STATIC, 2, 1, 0, 0, 0, 0,
                    ImmutableMethodReference(report.first, "c", listOf(report.second, "Ljava/lang/String;"), "V"),
                ),
            )
        } + ImmutableInstruction10x(Opcode.RETURN_VOID)
        return classDef(
            type,
            method("<clinit>", emptyList(), 1, initialiser, PUBLIC_STATIC or AccessFlags.CONSTRUCTOR.value),
            method("a", listOf(JSON_READER), 2, read),
        )
    }

    /** The app's code for the top line of a post, as it is in Reddit 2026.40.0. */
    fun metadataCell(type: String = "Lstub/uuu;", alsoInsistsOn: List<String> = emptyList()): ClassDef = reader(
        type,
        names = listOf(
            "id", "publisherAttribution", "createdAt", "authorName", "color", "detailsString", "detailsLink",
            "iconPath", "iconShape", "isJoinButtonShown", "joinSubredditId", "isOverflowButtonHidden", "mediaPath",
            "mediaDomain", "isRecommended", "statusIndicators", "isBrandAffiliate", "viewCount", "modUserNoteLabel",
            "trend",
        ) + alsoInsistsOn,
        insistsOn = listOf(
            "isBrandAffiliate", "statusIndicators", "isRecommended", "isOverflowButtonHidden", "isJoinButtonShown",
            "iconShape", "iconPath", "color", "createdAt", "id",
        ) + alsoInsistsOn,
    )

    private fun constString(register: Int, text: String): Instruction =
        ImmutableInstruction21c(Opcode.CONST_STRING, register, ImmutableStringReference(text))

    private fun method(
        name: String,
        parameters: List<String>,
        registers: Int,
        instructions: List<Instruction>,
        flags: Int = PUBLIC_STATIC,
    ) = ImmutableMethod(
        "",
        name,
        parameters.map { ImmutableMethodParameter(it, null, null) },
        "V",
        flags,
        null,
        null,
        ImmutableMethodImplementation(registers, instructions, null, null),
    )

    private fun classDef(type: String, vararg methods: ImmutableMethod): ClassDef = ImmutableClassDef(
        type,
        AccessFlags.PUBLIC.value,
        "Ljava/lang/Object;",
        null,
        null,
        null,
        null,
        methods.map { ImmutableMethod(type, it.name, it.parameters, it.returnType, it.accessFlags, null, null, it.implementation) },
    )
}
