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

    companion object {
        const val SCHEMA_VERSION = "1"
        const val FILE = "config/quality/mutation-release-acceptance.yml"
    }
}

object MutationReleaseAcceptanceLoader {
    private const val MAX_ALIASES = 20
    private val IDENTITY = Regex("^[0-9a-f]{64}$")

    /** Returns null when the ledger is absent (the fail-closed default). */
    fun loadOrNull(repositoryRoot: File): MutationReleaseAcceptance? {
        val file = File(repositoryRoot, MutationReleaseAcceptance.FILE)
        if (!file.isFile) return null
        return load(file)
    }

    fun load(file: File): MutationReleaseAcceptance {
        val raw = parse(file)
        val schemaVersion = schemaVersion(raw)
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

    private fun schemaVersion(raw: Map<*, *>): String {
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
        val identity = requireIdentity(entry, index)
        val kind = requireKind(entry, index)
        return MutationReleaseAcceptanceEntry(
            identity = identity,
            kind = kind,
            family = required(entry, "family", index),
            module = required(entry, "module", index),
            className = required(entry, "className", index),
            method = required(entry, "method", index),
            reason = required(entry, "reason", index),
        )
    }

    private fun requireIdentity(
        entry: Map<*, *>,
        index: Int,
    ): String {
        val identity = required(entry, "identity", index)
        if (!IDENTITY.matches(identity)) {
            throw GradleException(
                "mutation-release-acceptance.yml: identities[$index].identity must be a canonical 64-hex identity",
            )
        }
        return identity
    }

    private fun requireKind(
        entry: Map<*, *>,
        index: Int,
    ): String {
        val kind = required(entry, "kind", index)
        if (kind != "removal" && kind != "newSurvivor") {
            throw GradleException(
                "mutation-release-acceptance.yml: identities[$index].kind must be 'removal' or 'newSurvivor'",
            )
        }
        return kind
    }

    private fun required(
        raw: Map<*, *>,
        name: String,
    ): String = required(raw, name, -1)

    private fun required(
        raw: Map<*, *>,
        name: String,
        index: Int,
    ): String {
        val where = if (index >= 0) "identities[$index].$name" else name
        return raw[name]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw GradleException("mutation-release-acceptance.yml: $where must not be empty")
    }
}
