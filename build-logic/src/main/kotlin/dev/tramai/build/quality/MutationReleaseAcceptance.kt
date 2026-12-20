package dev.tramai.build.quality

import org.gradle.api.GradleException
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.error.YAMLException
import java.io.File
import java.io.IOException

/**
 * Release mutation-drift acceptance ledger (TASK 08i).
 *
 * A deliberately narrow, version-scoped owner-ratified risk acceptance for PRE-EXISTING
 * mutation-authority drift only. It is NOT a general mutation-gate bypass:
 *
 *  - It applies only when the project version is exactly the ledger's declared version
 *    (0.7.0); every other version ignores it and fails closed.
 *  - It downgrades only the drift diagnostics whose canonical identity is named in this
 *    ledger (M21 removal, M06/M34 new survivor) to visible warnings.
 *  - It NEVER downgrades a KILLED->NON_KILLED regression (M01), an analyzer/semantics/schema
 *    drift, a family/target narrowing, or any identity not listed here.
 *  - The fresh canonical measurement still runs; the ledger does not replace it.
 *
 * The trust model mirrors the existing audit ledgers: each entry names one historically
 * established identity with an adjudication reason and owner audit fields. See
 * docs/roadmap/0.7.0/ACCEPTANCE-0.7.0-MUTATION-DRIFT.md.
 */
data class MutationReleaseAcceptanceEntry(
    val identity: String,
    val kind: String,
    val family: String,
    val module: String,
    val className: String,
    val method: String,
    val reason: String,
)

data class MutationReleaseAcceptance(
    val schemaVersion: String,
    val version: String,
    val reason: String,
    val authorizedBy: String,
    val authorizedAt: String,
    val identities: Map<String, MutationReleaseAcceptanceEntry>,
) {
    val acceptedIdentities: Set<String> get() = identities.keys

    /**
     * The single release this acceptance is hard-scoped to is [RELEASE_VERSION]; the eligible
     * version is never read from the ledger, so editing [version] cannot enable acceptance for
     * another release.
     */
    fun appliesTo(projectVersion: String): Boolean = projectVersion == RELEASE_VERSION

    /**
     * A diagnostic is accepted only when it is a FAILURE whose canonical identity is named in this
     * ledger AND the entry [MutationReleaseAcceptanceEntry.kind] matches the diagnostic's
     * mutation-ratchet class:
     *
     *  - `removal`     -> M21 only (a base identity absent from the candidate population).
     *  - `newSurvivor` -> M06 (new NON_KILLED identity) or the historical M34 missing-measurement
     *    proof ("no proof of the canonical fresh measurement exists").
     *  - `nondeterministicSurvivor` -> M05 (stale tool-limitation classification retained while the
     *    mutant is KILLED) or M29 (the classified mutant is no longer a NON_KILLED survivor), and
     *    ONLY when the fresh canonical measurement records the named identity as KILLED. This is the
     *    TASK 08k nondeterminism acceptance for a tool-limitation survivor that PIT scores as
     *    TIMED_OUT in some probes and KILLED in others.
     *
     * Everything else stays blocking by construction: M01 (KILLED->NON_KILLED regression), M31
     * (self-authorization), M32 (row mismatch), M33 (analyzer semantics), the M34 population-digest
     * mismatch, and every analyzer/semantics/schema/family/target diagnostic. Matching uses the
     * diagnostic's own code and rendered M-number prefix, so an unlisted or differently-classed
     * violation is never accepted even if its identity happened to appear in the ledger.
     *
     * [candidateOutcome] is the canonical outcome the fresh measurement recorded for the diagnostic's
     * identity, or null when the identity is absent from the candidate population. It is consulted
     * ONLY by the `nondeterministicSurvivor` kind, which downgrades M05/M29 only when the mutant is
     * genuinely KILLED; every other kind ignores it. Passing the wrong value can never widen an
     * acceptance, because the other kinds never read it.
     */
    fun accepts(
        diagnostic: VerificationDiagnostic,
        candidateOutcome: String? = null,
    ): Boolean {
        val entry = listedEntry(diagnostic) ?: return false
        return matchesKind(entry.kind, mutationRatchetClass(diagnostic), candidateOutcome)
    }

    /** The ledger entry for a FAILURE diagnostic that carries a listed canonical identity. */
    private fun listedEntry(diagnostic: VerificationDiagnostic): MutationReleaseAcceptanceEntry? =
        diagnostic
            .takeIf { it.severity == DiagnosticSeverity.FAILURE }
            ?.findingId
            ?.let { identities[it] }

    /** Whether the ledger [kind] admits the diagnostic's classified mutation-ratchet [mClass]. */
    private fun matchesKind(
        kind: String,
        mClass: MutationRatchetClass?,
        candidateOutcome: String?,
    ): Boolean =
        when (kind) {
            "removal" -> {
                mClass == MutationRatchetClass.M21_REMOVAL
            }

            "newSurvivor" -> {
                mClass == MutationRatchetClass.M06_NEW_SURVIVOR ||
                    mClass == MutationRatchetClass.M34_MISSING_PROOF
            }

            "nondeterministicSurvivor" -> {
                (
                    mClass == MutationRatchetClass.M05_STALE_CLASSIFICATION ||
                        mClass == MutationRatchetClass.M29_INVALID_CLASSIFICATION
                ) &&
                    candidateOutcome == KILLED_OUTCOME
            }

            else -> {
                false
            }
        }

    companion object {
        const val SCHEMA_VERSION = "1"
        const val FILE = "config/quality/mutation-release-acceptance.yml"

        /**
         * The single release this acceptance is hard-scoped to. This is a compile-time constant
         * and is never read from the ledger, so editing the ledger version field can never
         * enable acceptance for another release. The ledger is honoured only when it declares
         * this exact version; any other declared version is rejected (fail-closed).
         */
        const val RELEASE_VERSION = "0.7.0"

        /** The canonical outcome the nondeterministicSurvivor acceptance requires. */
        const val KILLED_OUTCOME = "KILLED"
    }
}

object MutationReleaseAcceptanceLoader {
    private const val MAX_ALIASES = 20
    private val IDENTITY = Regex("^[0-9a-f]{64}$")
    private val KIND = Regex("^(removal|newSurvivor|nondeterministicSurvivor)$")

    /** Returns null when the ledger is absent (the fail-closed default). */
    fun loadOrNull(repositoryRoot: File): MutationReleaseAcceptance? {
        val file = File(repositoryRoot, MutationReleaseAcceptance.FILE)
        if (!file.isFile) return null
        return load(file)
    }

    fun load(file: File): MutationReleaseAcceptance {
        val raw = parse(file)
        val schemaVersion = requireSchemaVersion(raw)
        val version = required(raw, "version")
        val reason = required(raw, "reason")
        val authorizedBy = required(raw, "authorizedBy")
        val authorizedAt = required(raw, "authorizedAt")
        val identities = identities(raw)
        ensureUnique(identities)
        return MutationReleaseAcceptance(
            schemaVersion = schemaVersion,
            version = version,
            reason = reason,
            authorizedBy = authorizedBy,
            authorizedAt = authorizedAt,
            identities = identities.associateBy { it.identity },
        )
    }

    private fun parse(file: File): Map<*, *> {
        val loaded =
            try {
                val options =
                    LoaderOptions().apply {
                        isAllowDuplicateKeys = false
                        maxAliasesForCollections = MAX_ALIASES
                    }
                Yaml(options).load<Any?>(file.readText(Charsets.UTF_8)) ?: emptyMap<Any?, Any?>()
            } catch (e: IOException) {
                throw GradleException("Invalid mutation-release-acceptance.yml: ${e.message}", e)
            } catch (e: YAMLException) {
                throw GradleException("Invalid mutation-release-acceptance.yml: ${e.message}", e)
            }
        return requireMapping(loaded)
    }

    private fun requireMapping(value: Any?): Map<*, *> =
        value as? Map<*, *> ?: throw GradleException("mutation-release-acceptance.yml must contain a mapping")

    private fun requireSchemaVersion(raw: Map<*, *>): String {
        val value =
            raw["schemaVersion"]?.toString()
                ?: throw GradleException("mutation-release-acceptance.yml: schemaVersion is required")
        if (value != MutationReleaseAcceptance.SCHEMA_VERSION) {
            throw GradleException("Unsupported mutation-release-acceptance.yml schemaVersion '$value'")
        }
        return value
    }

    private fun identities(raw: Map<*, *>): List<MutationReleaseAcceptanceEntry> {
        val list =
            raw["identities"] as? List<*>
                ?: throw GradleException("mutation-release-acceptance.yml: identities must be a list")
        return list.mapIndexed(::parseEntry)
    }

    private fun ensureUnique(entries: List<MutationReleaseAcceptanceEntry>) {
        val seen = mutableSetOf<String>()
        for (entry in entries) {
            if (!seen.add(entry.identity)) {
                throw GradleException("mutation-release-acceptance.yml: duplicate identity '${entry.identity}'")
            }
        }
    }

    private fun parseEntry(
        index: Int,
        item: Any?,
    ): MutationReleaseAcceptanceEntry {
        val entry =
            item as? Map<*, *>
                ?: throw GradleException("mutation-release-acceptance.yml: identities[$index] must be a mapping")
        return MutationReleaseAcceptanceEntry(
            identity = requireCanonical(entry, "identity", index, IDENTITY),
            kind = requireCanonical(entry, "kind", index, KIND),
            family = required(entry, "family", index),
            module = required(entry, "module", index),
            className = required(entry, "className", index),
            method = required(entry, "method", index),
            reason = required(entry, "reason", index),
        )
    }

    private fun required(
        raw: Map<*, *>,
        name: String,
        index: Int = -1,
    ): String {
        val where = if (index >= 0) "identities[$index].$name" else name
        return raw[name]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw GradleException("mutation-release-acceptance.yml: $where must not be empty")
    }

    private fun requireCanonical(
        raw: Map<*, *>,
        name: String,
        index: Int,
        pattern: Regex,
    ): String {
        val value = required(raw, name, index)
        if (!pattern.matches(value)) {
            throw GradleException(
                "mutation-release-acceptance.yml: identities[$index].$name is not in the required form",
            )
        }
        return value
    }
}

/**
 * The mutation-ratchet diagnostic classes the 0.7.0 release acceptance may downgrade. Anything
 * outside this vocabulary (M01 regression, M31/M32/M33, the M34 population-digest mismatch, and
 * every analyzer/semantics/schema/family/target diagnostic) is never accepted.
 */
enum class MutationRatchetClass {
    M21_REMOVAL,
    M06_NEW_SURVIVOR,
    M34_MISSING_PROOF,
    M05_STALE_CLASSIFICATION,
    M29_INVALID_CLASSIFICATION,
}

/**
 * Classifies a mutation-ratchet diagnostic by its rendered M-number prefix and code, disambiguating
 * the two M34 forms (missing measurement proof vs population-digest mismatch) that share a code.
 * Returns null for anything outside the accepted drift vocabulary.
 */
fun mutationRatchetClass(diagnostic: VerificationDiagnostic): MutationRatchetClass? {
    val message = diagnostic.message
    return when {
        message.startsWith("M21:") &&
            diagnostic.code == DiagnosticCode.MUTATION_RATCHET_TARGET_DRIFT -> {
            MutationRatchetClass.M21_REMOVAL
        }

        message.startsWith("M06:") &&
            diagnostic.code == DiagnosticCode.MUTATION_RATCHET_NEW_SURVIVOR -> {
            MutationRatchetClass.M06_NEW_SURVIVOR
        }

        message.startsWith("M34:") &&
            diagnostic.code == DiagnosticCode.MUTATION_RATCHET_ADMISSION_MISMATCH &&
            message.contains("no proof of the canonical fresh measurement exists") -> {
            MutationRatchetClass.M34_MISSING_PROOF
        }

        message.startsWith("M05:") &&
            diagnostic.code == DiagnosticCode.MUTATION_RATCHET_CLASSIFICATION_INVALID -> {
            MutationRatchetClass.M05_STALE_CLASSIFICATION
        }

        message.startsWith("M29:") &&
            diagnostic.code == DiagnosticCode.MUTATION_RATCHET_CLASSIFICATION_INVALID -> {
            MutationRatchetClass.M29_INVALID_CLASSIFICATION
        }

        else -> {
            null
        }
    }
}
