package dev.tramai.build.quality

import org.gradle.api.GradleException
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.error.YAMLException
import java.io.File

/**
 * Parses `config/quality/mutation-authority-retirements.yml` (R071-04B3B-1, M48-M55).
 *
 * Absent file -> [MutationAuthorityRetirements.NONE] (fail-closed: no retirement authority exists).
 * Present but malformed, incomplete, duplicate, or overlapping -> hard [GradleException].
 */
object MutationAuthorityRetirementLoader {
    const val FILE_NAME = "config/quality/mutation-authority-retirements.yml"

    private const val SCHEMA_VERSION = "1"
    private const val MAX_ALIASES = 20

    fun load(repositoryRoot: File): MutationAuthorityRetirements {
        val file = File(repositoryRoot, FILE_NAME)
        if (!file.isFile) return MutationAuthorityRetirements.NONE
        val raw = readYaml(file)
        RetirementYamlFields.requireOnlyKnownKeys(raw, RetirementYamlFields.TOP_LEVEL_KEYS, "root")
        val schemaVersion = requireSchemaVersion(raw)
        val retirements = parseList(raw, "retirements", required = true).mapIndexed(::parsePending)
        val executed = parseList(raw, "executed", required = false).mapIndexed(::parseExecuted)
        val withdrawals = parseList(raw, "withdrawals", required = false).mapIndexed(::parseWithdrawal)
        validateCrossSectionInvariants(retirements, executed, withdrawals)
        return MutationAuthorityRetirements(
            schemaVersion = schemaVersion,
            retirements = retirements,
            executed = executed,
            withdrawals = withdrawals,
        )
    }

    private fun readYaml(file: File): Map<String, Any?> {
        val options =
            LoaderOptions().apply {
                isAllowDuplicateKeys = false
                maxAliasesForCollections = MAX_ALIASES
            }
        val text = file.readText(Charsets.UTF_8)
        return try {
            @Suppress("UNCHECKED_CAST")
            Yaml(options).load<Map<String, Any?>>(text)
                ?: throw GradleException("$FILE_NAME: YAML document must be a non-empty mapping")
        } catch (e: YAMLException) {
            throw GradleException("Invalid $FILE_NAME: ${e.message}", e)
        }
    }

    private fun requireSchemaVersion(raw: Map<String, Any?>): String {
        val version =
            raw["schemaVersion"]?.toString()
                ?: throw GradleException("$FILE_NAME: schemaVersion is required")
        if (version != SCHEMA_VERSION) {
            throw GradleException("Unsupported $FILE_NAME schemaVersion '$version'")
        }
        return version
    }

    private fun parseList(
        raw: Map<String, Any?>,
        section: String,
        required: Boolean,
    ): List<Map<*, *>> {
        val value = raw[section]
        if (value == null && !required) return emptyList()
        val list = value as? List<*> ?: throw GradleException("$FILE_NAME: '$section' must be a list")
        return list.mapIndexed { index, item ->
            item as? Map<*, *> ?: throw GradleException("$FILE_NAME: $section[$index] must be a mapping")
        }
    }

    private fun parsePending(
        index: Int,
        entry: Map<*, *>,
    ): MutationAuthorityRetirement {
        val ctx = "retirements[$index]"
        RetirementYamlFields.requireOnlyKnownKeys(entry, RetirementYamlFields.PENDING_KEYS, ctx)
        val populationDigest = RetirementYamlFields.requireDigest(entry, "populationDigest", ctx)
        val certificates = parseCertificates(entry, ctx, populationDigest)
        return MutationAuthorityRetirement(
            populationDigest = populationDigest,
            admissionCount = RetirementYamlFields.requirePositiveInt(entry, "admissionCount", ctx),
            admissionSetDigest = RetirementYamlFields.requireDigest(entry, "admissionSetDigest", ctx),
            admissionPayloadDigest = RetirementYamlFields.requireDigest(entry, "admissionPayloadDigest", ctx),
            certificates = certificates,
            fromBaseSha = RetirementYamlFields.requireSha(entry, "fromBaseSha", ctx),
            reason = RetirementYamlFields.requireText(entry, "reason", ctx),
            issue = RetirementYamlFields.optionalText(entry, "issue"),
            targetPhase = RetirementYamlFields.optionalText(entry, "targetPhase"),
            authorizedBy = RetirementYamlFields.requireText(entry, "authorizedBy", ctx),
            authorizedAt = RetirementYamlFields.requireText(entry, "authorizedAt", ctx),
        )
    }

    private fun parseExecuted(
        index: Int,
        entry: Map<*, *>,
    ): MutationAuthorityExecutedRetirement {
        val ctx = "executed[$index]"
        RetirementYamlFields.requireOnlyKnownKeys(entry, RetirementYamlFields.EXECUTED_KEYS, ctx)
        val populationDigest = RetirementYamlFields.requireDigest(entry, "populationDigest", ctx)
        val certificates = parseCertificates(entry, ctx, populationDigest)
        return MutationAuthorityExecutedRetirement(
            populationDigest = populationDigest,
            admissionCount = RetirementYamlFields.requirePositiveInt(entry, "admissionCount", ctx),
            admissionSetDigest = RetirementYamlFields.requireDigest(entry, "admissionSetDigest", ctx),
            admissionPayloadDigest = RetirementYamlFields.requireDigest(entry, "admissionPayloadDigest", ctx),
            certificates = certificates,
            proposedFromBaseSha = RetirementYamlFields.requireSha(entry, "proposedFromBaseSha", ctx),
            executedFromBaseSha = RetirementYamlFields.requireSha(entry, "executedFromBaseSha", ctx),
            reason = RetirementYamlFields.requireText(entry, "reason", ctx),
            issue = RetirementYamlFields.optionalText(entry, "issue"),
            targetPhase = RetirementYamlFields.optionalText(entry, "targetPhase"),
            authorizedBy = RetirementYamlFields.requireText(entry, "authorizedBy", ctx),
            authorizedAt = RetirementYamlFields.requireText(entry, "authorizedAt", ctx),
        )
    }

    private fun parseWithdrawal(
        index: Int,
        entry: Map<*, *>,
    ): MutationAuthorityRetirementWithdrawal {
        val ctx = "withdrawals[$index]"
        RetirementYamlFields.requireOnlyKnownKeys(entry, RetirementYamlFields.WITHDRAWAL_KEYS, ctx)
        val populationDigest = RetirementYamlFields.requireDigest(entry, "populationDigest", ctx)
        val certificates = parseCertificates(entry, ctx, populationDigest)
        return MutationAuthorityRetirementWithdrawal(
            populationDigest = populationDigest,
            admissionCount = RetirementYamlFields.requirePositiveInt(entry, "admissionCount", ctx),
            admissionSetDigest = RetirementYamlFields.requireDigest(entry, "admissionSetDigest", ctx),
            admissionPayloadDigest = RetirementYamlFields.requireDigest(entry, "admissionPayloadDigest", ctx),
            certificates = certificates,
            proposedFromBaseSha = RetirementYamlFields.requireSha(entry, "proposedFromBaseSha", ctx),
            withdrawnFromBaseSha = RetirementYamlFields.requireSha(entry, "withdrawnFromBaseSha", ctx),
            reason = RetirementYamlFields.requireText(entry, "reason", ctx),
            issue = RetirementYamlFields.optionalText(entry, "issue"),
            targetPhase = RetirementYamlFields.optionalText(entry, "targetPhase"),
            authorizedBy = RetirementYamlFields.requireText(entry, "authorizedBy", ctx),
            authorizedAt = RetirementYamlFields.requireText(entry, "authorizedAt", ctx),
        )
    }

    private fun parseCertificates(
        entry: Map<*, *>,
        parentCtx: String,
        expectedPopulationDigest: String,
    ): List<RetiredCertificateBinding> {
        val raw = entry["certificates"] ?: return emptyList()
        val list =
            raw as? List<*>
                ?: throw GradleException("$FILE_NAME: $parentCtx.certificates must be a list")
        val parsed =
            list.mapIndexed { certIndex, item ->
                val map =
                    item as? Map<*, *>
                        ?: throw GradleException("$FILE_NAME: $parentCtx.certificates[$certIndex] must be a mapping")
                RetirementYamlFields.parseCertificateBinding(map, "$parentCtx.certificates[$certIndex]")
            }
        validateCertificateBindings(parsed, parentCtx, expectedPopulationDigest)
        return parsed
    }

    private fun validateCertificateBindings(
        certificates: List<RetiredCertificateBinding>,
        parentCtx: String,
        expectedPopulationDigest: String,
    ) {
        val seen = mutableSetOf<String>()
        for (cert in certificates) {
            if (!seen.add(cert.fromDigest)) {
                throw GradleException(
                    "$FILE_NAME: $parentCtx declares duplicate certificate fromDigest '${cert.fromDigest}'",
                )
            }
            if (cert.fromDigest != expectedPopulationDigest) {
                throw GradleException(
                    "$FILE_NAME: $parentCtx certificate fromDigest '${cert.fromDigest}' does not match " +
                        "populationDigest '$expectedPopulationDigest'",
                )
            }
        }
    }

    private fun validateCrossSectionInvariants(
        retirements: List<MutationAuthorityRetirement>,
        executed: List<MutationAuthorityExecutedRetirement>,
        withdrawals: List<MutationAuthorityRetirementWithdrawal>,
    ) {
        RetirementYamlFields.requireUniqueKeys(
            retirements.map { it.populationDigest },
            "retirements",
            "populationDigest",
        )
        RetirementYamlFields.requireUniqueKeys(
            executed.map { it.populationDigest },
            "executed",
            "populationDigest",
        )
        RetirementYamlFields.requireUniqueKeys(
            withdrawals.map { "${it.populationDigest}@${it.proposedFromBaseSha}->${it.withdrawnFromBaseSha}" },
            "withdrawals",
            "(populationDigest, proposedFromBaseSha, withdrawnFromBaseSha)",
        )
        val overlappingDigests =
            retirements.map { it.populationDigest }.toSet() intersect executed.map { it.populationDigest }.toSet()
        if (overlappingDigests.isNotEmpty()) {
            throw GradleException(
                "$FILE_NAME: populationDigest ${overlappingDigests.sorted()} appears in both pending " +
                    "'retirements' and 'executed' history",
            )
        }
    }
}
