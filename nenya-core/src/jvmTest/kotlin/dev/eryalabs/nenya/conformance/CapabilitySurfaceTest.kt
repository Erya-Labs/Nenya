package dev.eryalabs.nenya.conformance

import dev.eryalabs.nenya.delivery.DeliveryEvidence
import dev.eryalabs.nenya.payment.PaymentCheck
import dev.eryalabs.nenya.payment.VerifiedPayment
import dev.eryalabs.nenya.seam.SeamCapability
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * §17's last paragraph made executable: the capability surface is checked against the
 * specification and against the compiled library, never against the hand that wrote it.
 *
 * ### The vacuity this file exists to answer
 *
 * A hand-written item-to-status map is a transcription. A test asserting that map against a set
 * the same implementer typed into the test proves the two files agree and nothing else — the
 * failure every other vocabulary in this library was built to avoid (`NenyaTags` is held equal to
 * §5.3 parsed at test time, T6's transition table to §11.2). So three anchors, none of them
 * inside this repository's own opinion:
 *
 * 1. §17's item numbers and the section references each item cites are **parsed out of the
 *    document** and held equal to the surface's, so the count is derived and a revision that moved
 *    an obligation turns this red;
 * 2. every item claimed done names a class that must be found by reflection in
 *    `build/classes/kotlin/jvm/main`, and every item claimed not done names a not-performed constant;
 * 3. the not-performed union is re-derived from the three enums' constants and held equal.
 *
 * Both evidence rules are applied through [evidenceProblem], which is also run against
 * deliberately broken items — so the anchor is proved able to fail rather than assumed to be.
 *
 * ### Where these tests run
 *
 * Anchor 2 (evidence classes found in the main output tree), anchor 3 (the union re-derived through
 * `getEnumConstants()`) and the package sweeps are `java.lang.reflect`, so those tests run on the JVM
 * only. Anchor 1 (the §17 parse), the union's exclusions and the report need no reflection: they are
 * in [PortableCapabilitySurfaceTest] in `src/commonTest`, which this class extends, so they keep their
 * `CapabilitySurfaceTest` names and run on JavaScript as well.
 */
class CapabilitySurfaceTest : PortableCapabilitySurfaceTest() {

    private companion object {

        const val PACKAGE: String = "dev.eryalabs.nenya.conformance"

        /** The classes this package's sweep is about, by name rather than by count. */
        val EXPECTED_BY_NAME: Set<String> = setOf(
            "Capabilities",
            "ConformanceItem",
            "ConformanceStatus",
        )

        /** §14 item 12's forbidden types, primitive and boxed, as they appear in a `typeName`. */
        val FLOATING_POINT = Regex("""\b(double|float|java\.lang\.Double|java\.lang\.Float)\b""")

        /**
         * STOP RULE 12's forbidden type, in **both** spellings a `typeName` can give it.
         *
         * A bare Kotlin `Boolean` parameter is the JVM primitive and prints `boolean`; the same type
         * inside a generic is boxed and prints `java.lang.Boolean`. A sweep that checked only one of
         * the two would pass on exactly the shape this rule is about.
         */
        val BOOLEAN_SPELLINGS: List<String> = listOf("boolean", "java.lang.Boolean")

        /** The three enums the union is drawn from, by name, so a rename there turns this red. */
        val CAPABILITY_ENUMS: List<String> = listOf(
            "dev.eryalabs.nenya.payment.PaymentCheck",
            "dev.eryalabs.nenya.delivery.DeliveryCheck",
            "dev.eryalabs.nenya.seam.SeamCapability",
        )

        /**
         * Whether [typeName] names [sought] itself or names it inside a generic's type arguments.
         *
         * A bare `contains` is wrong: `java.lang.StringBuilder` contains `java.lang.String`, and
         * `java.util.function.BooleanSupplier` would answer for `Boolean`. So the match is on a whole
         * type token — the character either side must not continue an identifier.
         *
         * Written out rather than expressed as a pattern, and kept in this file rather than borrowed
         * from another package's sweep: this repository keeps one reflection helper per package on
         * purpose, because a shared one would be a single sweep deciding at run time which package it
         * is about.
         */
        fun namesType(typeName: String, sought: String): Boolean {
            var from = 0
            while (true) {
                val at = typeName.indexOf(sought, from)
                if (at < 0) return false
                val before = if (at == 0) ' ' else typeName[at - 1]
                val afterAt = at + sought.length
                val after = if (afterAt >= typeName.length) ' ' else typeName[afterAt]
                if (!continuesIdentifier(before) && !continuesIdentifier(after)) return true
                from = at + 1
            }
        }

        private fun continuesIdentifier(c: Char): Boolean =
            c.isLetterOrDigit() || c == '.' || c == '$' || c == '_'
    }

    // -----------------------------------------------------------------------------------------
    // The §17 anchor.
    // -----------------------------------------------------------------------------------------

    // -----------------------------------------------------------------------------------------
    // The evidence anchor, and the controls proving it can fail.
    // -----------------------------------------------------------------------------------------

    /** Every published item's status is backed by something a machine can check. */
    @Test
    fun `every item carries machine-checkable evidence for its own status`() {
        for (item in Capabilities.ITEMS) {
            assertNull(
                evidenceProblem(item),
                "§17 item ${item.number} claims ${item.status} without the evidence that status " +
                    "requires: ${evidenceProblem(item)}",
            )
        }
    }

    /**
     * The control that proves the anchor discriminates, and the mutation T12 names: claim an item
     * as performed with nothing to point at, and the evidence anchor must refuse it.
     *
     * Built from §17 item 4's real values with its evidence classes emptied, which is what the item
     * looked like before §7.2's equality check existed. The item itself is [ConformanceStatus.PARTIAL]
     * now; the shape this control is about — a status claiming work with no class in the main output
     * tree to name — is unchanged, and is still the mutation T12 asks for.
     */
    @Test
    fun `an item claimed performed with no class to name fails the evidence anchor`() {
        val real = Capabilities.item(4) ?: fail("§17 item 4 is not published")
        assertEquals(ConformanceStatus.PARTIAL, real.status)

        val flipped = ConformanceItem(
            number = real.number,
            status = ConformanceStatus.PERFORMED_HERE,
            specSections = real.specSections,
            evidenceClasses = emptySet(),
            notPerformed = emptySet(),
            note = real.note,
        )

        val problem = evidenceProblem(flipped)
        assertNotNull(
            problem,
            "claiming PERFORMED_HERE with no class to name must fail the evidence anchor",
        )
        assertTrue("class" in problem, "the refusal must name the missing evidence: $problem")
    }

    /**
     * §17 item 4's other half, which the same item's `PARTIAL` must not quietly drop.
     *
     * §7.2's pubkey-equality check is performed here; §7.1's encryption, the **decryption** — which
     * is the caller's — and §7.3's `kind:10050` publication are not, and nothing in the channel
     * package changes that: it opens no socket and encrypts nothing. Dropping one of the three from
     * the item's `notPerformed` set would be the §17 over-claim in miniature, and T12's union rule
     * is one-directional — it requires every constant an item names to be in the union, not that an
     * item keeps naming one. So this is the direction that would otherwise go unchecked.
     */
    @Test
    fun `item 4 still names every seam capability its partial status does not perform`() {
        val item = Capabilities.item(4) ?: fail("§17 item 4 is not published")

        assertEquals(
            setOf(
                SeamCapability.NIP44_ENCRYPTION,
                SeamCapability.NIP44_DECRYPTION,
                SeamCapability.RELAY_PUBLISH,
            ),
            item.notPerformed,
            "§7.2's equality check is done here and none of these three is; an item that claimed " +
                "otherwise would be reporting an unverified thing as verified (§17)",
        )
        assertNull(evidenceProblem(item), "and the classes it names must be in the main output tree")
        assertEquals(
            emptyList(),
            listOf("order id (§7.4)", "the provider asks for (§7.6)").filter { it !in item.note },
            "the two checks of §7 that are the client's must stay named in the note (§17)",
        )
    }

    /**
     * The failure §7.1's envelope made cheap: item 4 gained `GiftWrap`, `SealedMessage` and
     * `OpenedMessage` as evidence, and the tempting next edit is to call the item done.
     *
     * It is not done. Sealing, wrapping and opening are *orchestrated* in that package and none of
     * their cryptography is performed by this library — the encryption and the decryption are the
     * injected signer's, the signature verdicts the injected `Secp256k1Ops`', and §7.3's
     * `kind:10050` publication needs a relay nothing here opens. So the three constants stay, and
     * [ConformanceStatus.PERFORMED_HERE] beside them must be refused: an item claiming a section is
     * performed here while still naming what it does not perform is the §17 over-claim with its own
     * counter-evidence attached.
     *
     * Distinct from the control above, which empties the evidence classes: this one keeps item 4
     * exactly as published and moves only the status, which is the edit a later task actually makes.
     */
    @Test
    fun `item 4 claimed performed while the NIP-44 constants remain fails the evidence anchor`() {
        val real = Capabilities.item(4) ?: fail("§17 item 4 is not published")
        assertEquals(ConformanceStatus.PARTIAL, real.status)
        assertTrue(
            SeamCapability.NIP44_ENCRYPTION in real.notPerformed &&
                SeamCapability.NIP44_DECRYPTION in real.notPerformed,
            "this control is about the NIP-44 constants surviving the status change, so item 4 " +
                "must carry them: it names ${real.notPerformed}",
        )

        val overclaimed = ConformanceItem(
            number = real.number,
            status = ConformanceStatus.PERFORMED_HERE,
            specSections = real.specSections,
            evidenceClasses = real.evidenceClasses,
            notPerformed = real.notPerformed,
            note = real.note,
        )

        val problem = evidenceProblem(overclaimed)
        assertNotNull(
            problem,
            "claiming §7.1's envelope PERFORMED_HERE while NIP-44 encryption and decryption are " +
                "still not performed must fail the evidence anchor",
        )
        assertTrue(
            "NIP44_ENCRYPTION" in problem && "NIP44_DECRYPTION" in problem,
            "the refusal must name the constants that contradict the claim: $problem",
        )
        // And the real item, with its real status, still passes — so the refusal above is the
        // status change and not something wrong with item 4 as published.
        assertNull(evidenceProblem(real), "§17 item 4 as published must satisfy the anchor")
    }

    /** The other direction: an item claiming nothing was done while pointing at work that was. */
    @Test
    fun `an item claimed not performed while naming a class fails the evidence anchor`() {
        val real = Capabilities.item(8) ?: fail("§17 item 8 is not published")
        assertEquals(ConformanceStatus.PERFORMED_HERE, real.status)

        val flipped = ConformanceItem(
            number = real.number,
            status = ConformanceStatus.NOT_PERFORMED_HERE,
            specSections = real.specSections,
            evidenceClasses = real.evidenceClasses,
            notPerformed = real.notPerformed,
            note = real.note,
        )

        assertNotNull(
            evidenceProblem(flipped),
            "an item claiming nothing was done must not also point at the classes that did it",
        )
    }

    /** A named class that does not exist in the main source tree fails, so the anchor is not a spelling. */
    @Test
    fun `an item naming a class that is not in src slash main fails the evidence anchor`() {
        val real = Capabilities.item(3) ?: fail("§17 item 3 is not published")

        val invented = ConformanceItem(
            number = real.number,
            status = real.status,
            specSections = real.specSections,
            evidenceClasses = setOf("dev.eryalabs.nenya.bid.PrivateBidCodec"),
            notPerformed = real.notPerformed,
            note = real.note,
        )

        val problem = evidenceProblem(invented)
        assertNotNull(problem, "a class nobody wrote must not count as evidence that it was")
        assertTrue("PrivateBidCodec" in problem, "the refusal must name what it could not find: $problem")
    }

    /**
     * A class that exists only in the **test** tree must not count either — the singular
     * `getResource` failure mode, in the one place it would be invisible.
     */
    @Test
    fun `an item naming a test-tree class fails the evidence anchor`() {
        val real = Capabilities.item(3) ?: fail("§17 item 3 is not published")
        // This very file: public to the JVM, mirrored into the same package name, absent from main.
        val testOnly = ConformanceItem(
            number = real.number,
            status = real.status,
            specSections = real.specSections,
            evidenceClasses = setOf("$PACKAGE.CapabilitySurfaceTest"),
            notPerformed = real.notPerformed,
            note = real.note,
        )

        assertNotNull(
            evidenceProblem(testOnly),
            "a test class satisfying an evidence claim is the singular-getResource failure with a " +
                "capability surface attached to it",
        )
    }

    // -----------------------------------------------------------------------------------------
    // The union.
    // -----------------------------------------------------------------------------------------

    /**
     * The union is re-derived here from the enums' constants through `getEnumConstants()` — the
     * reflective route, against the compiler-generated `entries` the surface uses — and held
     * equal.
     *
     * The two agree on values by construction; what this equality is for is the hand-written list
     * that would replace the derivation on the day somebody finds the derivation inconvenient, and
     * the constant added to one of the three enums that would then never be published. The
     * deletion control below is what proves the equality can fail at all.
     */
    @Test
    fun `the not-performed union is every constant the library does not perform`() {
        val expected = rederivedUnion()

        assertTrue(expected.isNotEmpty(), "the re-derived union is empty, so this proves nothing")
        assertEquals(
            expected,
            Capabilities.NOT_PERFORMED_HERE,
            "the published union must be the three enums' constants minus what the library " +
                "performs. A missing constant is a check this library does not do and does not say " +
                "it does not do, which is the §17 over-claim the surface exists to prevent.",
        )
        // Each group non-empty, so a broken derivation cannot pass by dropping one enum entirely.
        assertTrue(Capabilities.PAYMENT_CHECKS_NOT_PERFORMED.isNotEmpty())
        assertTrue(Capabilities.DELIVERY_CHECKS_NOT_PERFORMED.isNotEmpty())
        assertTrue(Capabilities.SEAM_CAPABILITIES_NOT_PERFORMED.isNotEmpty())
    }

    /** The mutation T12 names: delete one constant from the surface and the equality must fail. */
    @Test
    fun `a capability constant missing from the surface fails the union equality`() {
        val short = Capabilities.NOT_PERFORMED_HERE - PaymentCheck.INVOICE_AMOUNT

        assertNotEquals(
            rederivedUnion(),
            short,
            "dropping PaymentCheck.INVOICE_AMOUNT must break the union equality; it is the check " +
                "a provider sending a receipt for ten times the price is caught by",
        )
        assertTrue(
            PaymentCheck.INVOICE_AMOUNT in Capabilities.NOT_PERFORMED_HERE,
            "and the real surface must carry it",
        )
    }

    // -----------------------------------------------------------------------------------------
    // The report, and the structural rules of this package.
    // -----------------------------------------------------------------------------------------

    /**
     * The round's headline rule reaching this package too: no published member takes a `Boolean`.
     *
     * A capability surface that could be *told* what it verifies is not a capability surface. The
     * sweep is `PaymentStructureTest`'s, over `dev/eryalabs/nenya/conformance`, asserting its
     * classes by name for the reason that file gives.
     *
     * **It reads the generic parameter types, not the erased ones.** Until T36 this sweep compared
     * each entry of `parameterTypes` against `Boolean`, which sees the erased type: a published
     * `fun x(flags: List<Boolean>)` erases to `List` and satisfied the rule while accepting exactly
     * what the rule forbids, wrapped in a collection. [booleanIn] walks `genericParameterTypes` and
     * matches on `typeName` in both of that type's spellings, and the control below proves it
     * catches the wrapped form.
     *
     * Parameters only, and deliberately: the rule is about what this surface can be *told*. A
     * method that returns a boolean is this library stating a verdict, which is the whole point of
     * a capability surface.
     */
    @Test
    fun `no published member of this package accepts a Boolean`() {
        val published = MainClasses.published(PACKAGE)
        val found = published.map { it.name.removePrefix("$PACKAGE.") }.toSet()
        assertTrue(
            EXPECTED_BY_NAME.all { it in found },
            "the sweep must be looking at $EXPECTED_BY_NAME, not at whatever classpath entry it " +
                "landed on; it found $found",
        )

        var inspected = 0
        for (type in published) {
            val executables = type.constructors.toList() + MainClasses.methods(type)
            for (executable in executables) {
                inspected++
                assertNull(
                    booleanIn(executable),
                    "${type.simpleName}.${executable.name} takes a Boolean, as " +
                        "${booleanIn(executable)}. What this library verifies is a fact about its " +
                        "own code; a surface that can be told the answer publishes the caller's " +
                        "opinion.",
                )
            }
        }
        assertTrue(inspected > 10, "the sweep inspected only $inspected members, which is not the package")
    }

    /**
     * The control that proves the sweep above is not erasure-blind, fed to [booleanIn] — the sweep's
     * **own** predicate, not a second copy of it, because a control exercising a re-implementation
     * proves nothing about the one that runs.
     *
     * [BooleanParameterProbe] carries the shapes the erased check waved through: a `List<Boolean>`,
     * a `Map<String, Boolean>` and a `List<List<Boolean>>` all erase to their raw container, so
     * "no published member accepts a Boolean" was satisfied by a predicate that never matched them.
     * `direct` is caught by the old check and the new one alike, which is what shows the two
     * controls are testing different things; `permitted` is a generic of an allowed type, so the
     * rule is not merely "reject every generic".
     *
     * Its own probe class rather than a share of [FloatingPointProbe]: one helper answering two
     * predicates would make every control but one tautological.
     */
    @Test
    fun `the Boolean sweep catches a Boolean hidden inside a generic parameter`() {
        val probe = BooleanParameterProbe::class.java
        for (name in listOf("wrapped", "keyed", "nested")) {
            val method = probe.methods.single { it.name == name }
            assertNotNull(
                booleanIn(method),
                "BooleanParameterProbe.$name hides a Boolean and the sweep missed it — " +
                    "${method.genericParameterTypes.single().typeName} erases past an erased-type " +
                    "check",
            )
        }
        assertNotNull(
            booleanIn(probe.methods.single { it.name == "direct" }),
            "a bare Boolean parameter is what the erased check already caught; a converted sweep " +
                "that dropped it would have traded one blind spot for another",
        )
        assertNull(
            booleanIn(probe.methods.single { it.name == "permitted" }),
            "a List<String> is not evidence of anything being told to this surface",
        )
    }

    /** A probe, not a fixture: four parameter shapes this rule forbids, and one it permits. */
    @Suppress("unused")
    private class BooleanParameterProbe {
        fun wrapped(flags: List<Boolean>): Int = flags.size
        fun keyed(flags: Map<String, Boolean>): Int = flags.size
        fun nested(flags: List<List<Boolean>>): Int = flags.size
        fun direct(flag: Boolean): Int = if (flag) 1 else 0
        fun permitted(names: List<String>): Int = names.size
    }

    /**
     * §17 item 10's claim about §14 item 12, made checkable instead of asserted: no published
     * signature anywhere in this library mentions a `Double` or a `Float`.
     *
     * The packages are discovered from the main output tree rather than listed, so a package a
     * later task adds is swept without anybody remembering to add it here.
     *
     * **It reads the generic types, not the erased ones**, and that is not a detail. T11's review
     * found the same sweep shape elsewhere in this repository reading `parameterTypes` and
     * `returnType`, where a published `fun quote(): List<Double>` erases to `List` and satisfies
     * the assertion while handing a caller exactly the thing §14 item 12 forbids, wrapped in a
     * collection. [floatingPointIn] walks `genericParameterTypes`/`genericReturnType` and matches
     * on `typeName`, and the control below proves it catches the wrapped form.
     */
    @Test
    fun `no published signature in this library mentions floating-point money`() {
        val packages = MainClasses.allPackages()
        var inspected = 0
        for (packageName in packages) {
            for (type in MainClasses.published(packageName)) {
                val executables = type.constructors.toList() + MainClasses.methods(type)
                for (executable in executables) {
                    inspected++
                    assertNull(
                        floatingPointIn(executable),
                        "${type.name}.${executable.name} mentions " +
                            "${floatingPointIn(executable)}. §14 item 12 and §4.4: no " +
                            "floating-point money, ever — and a published signature is where one " +
                            "gets in.",
                    )
                }
            }
        }
        assertTrue(
            inspected > 200,
            "the library-wide sweep inspected only $inspected members across $packages, which is " +
                "not this library",
        )
    }

    /**
     * The control that proves the sweep above is not erasure-blind: a bare `Double`, a
     * `List<Double>` and a `Map<String, Float>` must all be caught, and a signature carrying
     * neither must not be.
     *
     * [FloatingPointProbe] is declared in this file precisely so the sweep has something it is
     * required to catch. Without it, "no published signature mentions a Double" is satisfied by a
     * predicate that never matches anything.
     */
    @Test
    fun `the floating-point sweep catches a Double hidden inside a generic type`() {
        val probe = FloatingPointProbe::class.java
        for (name in listOf("bare", "wrapped", "keyed", "parameter")) {
            val method = probe.methods.single { it.name == name }
            assertNotNull(
                floatingPointIn(method),
                "FloatingPointProbe.$name is floating-point money and the sweep missed it — " +
                    "${method.genericReturnType.typeName} erases past an erased-type check",
            )
        }
        val clean = probe.methods.single { it.name == "satoshis" }
        assertNull(floatingPointIn(clean), "an integer signature must not be flagged")
    }

    /** A probe, not a fixture: four shapes §14 item 12 forbids, and one it permits. */
    @Suppress("unused")
    private class FloatingPointProbe {
        fun bare(): Double = 0.0
        fun wrapped(): List<Double> = emptyList()
        fun keyed(): Map<String, Float> = emptyMap()
        fun parameter(price: Double): Long = price.toLong()
        fun satoshis(): Long = 0L
    }

    // -----------------------------------------------------------------------------------------
    // Helpers.
    // -----------------------------------------------------------------------------------------

    /**
     * The evidence rule, as one function, so the real items and the deliberately broken ones go
     * through the same code: `null` when [item]'s status is backed by what that status requires,
     * and a sentence naming the failure otherwise.
     *
     * - [ConformanceStatus.PERFORMED_HERE] — at least one class, and no not-performed constants.
     * - [ConformanceStatus.PARTIAL] — at least one of each.
     * - [ConformanceStatus.NOT_PERFORMED_HERE] — at least one constant, and no classes.
     *
     * Every named class must be found by reflection **in the main output tree**, which is what
     * stops an item naming something only the test tree has.
     */
    private fun evidenceProblem(item: ConformanceItem): String? {
        val wantsClasses = item.status != ConformanceStatus.NOT_PERFORMED_HERE
        val wantsConstants = item.status != ConformanceStatus.PERFORMED_HERE

        if (wantsClasses && item.evidenceClasses.isEmpty()) {
            return "status ${item.status} requires at least one class in the main source tree and names none"
        }
        if (!wantsClasses && item.evidenceClasses.isNotEmpty()) {
            return "status ${item.status} must name no class, and names ${item.evidenceClasses}"
        }
        if (wantsConstants && item.notPerformed.isEmpty()) {
            return "status ${item.status} requires at least one not-performed constant and names none"
        }
        if (!wantsConstants && item.notPerformed.isNotEmpty()) {
            return "status ${item.status} must name no not-performed constant, and names " +
                item.notPerformed.map(Capabilities::qualify)
        }
        for (name in item.evidenceClasses) {
            val packageName = name.substringBeforeLast('.')
            val found = MainClasses.of(packageName).any { it.name == name }
            if (!found) {
                return "the class $name is not in the main output tree for $packageName, so it is " +
                    "not evidence that anything was implemented"
            }
        }
        for (constant in item.notPerformed) {
            if (constant !in Capabilities.NOT_PERFORMED_HERE) {
                return "${Capabilities.qualify(constant)} is not in the published union"
            }
        }
        return null
    }

    /**
     * The first parameter of [executable] whose **generic** type mentions a `Boolean`, by name, or
     * `null` when none does.
     *
     * The parameter's `typeName` prints the parameterised form — `java.util.List<java.lang.Boolean>`
     * — so a whole-token match over it sees what a comparison against the erased `Class` cannot.
     * [namesType] is what keeps `BooleanSupplier`-shaped names from matching, and both spellings are
     * tried because the primitive and the boxed form print differently.
     *
     * The name returned is the whole parameter, not the token found in it, so the failure message
     * says `java.util.List<java.lang.Boolean>` rather than `java.lang.Boolean` — the wrapping is the
     * part a reader needs to see.
     */
    private fun booleanIn(executable: java.lang.reflect.Executable): String? =
        executable.genericParameterTypes
            .map { it.typeName }
            .firstOrNull { parameter -> BOOLEAN_SPELLINGS.any { namesType(parameter, it) } }

    /**
     * The first floating-point type [executable]'s **generic** signature mentions, or `null`.
     *
     * `typeName` prints the parameterised form — `java.util.List<java.lang.Double>` — so a
     * `contains` over it sees what an erased-type check cannot. The word boundaries matter: they
     * keep `java.lang.DoubleStream` and a class named `FloatingPoint` from matching.
     */
    private fun floatingPointIn(executable: java.lang.reflect.Executable): String? {
        val mentioned = executable.genericParameterTypes.map { it.typeName } +
            listOfNotNull((executable as? java.lang.reflect.Method)?.genericReturnType?.typeName)
        return mentioned.firstOrNull { FLOATING_POINT.containsMatchIn(it) }
    }

    /** The union, re-derived through `getEnumConstants()` rather than through `entries`. */
    private fun rederivedUnion(): Set<Enum<*>> {
        val performed: Set<Enum<*>> = buildSet {
            addAll(VerifiedPayment.CHECKS_PERFORMED_HERE)
            addAll(DeliveryEvidence.CHECKS_PERFORMED_HERE)
        }
        val union = LinkedHashSet<Enum<*>>()
        for (name in CAPABILITY_ENUMS) {
            val type = try {
                Class.forName(name, false, javaClass.classLoader)
            } catch (absent: ClassNotFoundException) {
                fail("$name was not found, so the union could not be re-derived: $absent")
            }
            val constants = type.enumConstants
                ?: fail("$name is not an enum, so the surface's derivation cannot be checked")
            assertTrue(constants.isNotEmpty(), "$name declares no constants")
            // Public: a capability surface publishing a constant a caller cannot name is a
            // statement nobody can act on.
            assertTrue(Modifier.isPublic(type.modifiers), "$name is not public")
            for (constant in constants) {
                val value = constant as Enum<*>
                if (value !in performed) union += value
            }
        }
        return union
    }
}
