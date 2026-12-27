package dev.tramai.build.quality

import org.gradle.api.GradleException

/** Shared strict field-parsing helpers for [MutationAuthorityRetirementLoader]. */
internal object RetirementYamlFields {
    private val DIGEST = Regex("[0-9a-f]{64}")
    private val COMMIT_SHA = Regex("[0-9a-f]{40}")
    private val ALGORITHMS =
        setOf(
            MutationAuthorityDigestCertificates.ALGORITHM_RAW_V1,
            MutationAuthorityDigestCertificates.ALGORITHM_AUTHORITY_V2,
        )

    val TOP_LEVEL_KEYS = setOf("schemaVersion", "retirements", "executed", "withdrawals")
    val PENDING_KEYS =
        setOf(
            "populationDigest",
            "admissionCount",
            "admissionSetDigest",
            "admissionPayloadDigest",
            "certificates",
            "fromBaseSha",
            "reason",
            "issue",
            "targetPhase",
            "authorizedBy",
            "authorizedAt",
        )
    val EXECUTED_KEYS =
        setOf(
            "populationDigest",
            "admissionCount",
            "admissionSetDigest",
            "admissionPayloadDigest",
            "certificates",
            "proposedFromBaseSha",
            "executedFromBaseSha",
            "reason",
            "issue",
            "targetPhase",
            "authorizedBy",
            "authorizedAt",
        )
    val WITHDRAWAL_KEYS =
        setOf(
            "populationDigest",
            "admissionCount",
            "admissionSetDigest",
            "admissionPayloadDigest",
            "certificates",
            "proposedFromBaseSha",
            "withdrawnFromBaseSha",
            "reason",
            "issue",
            "targetPhase",
            "authorizedBy",
            "authorizedAt",
        )
    val CERTIFICATE_KEYS =
        setOf(
            "fromAlgorithm",
            "fromDigest",
            "toAlgorithm",
            "toDigest",
            "admissionSetDigest",
            "fromBaseSha",
            "reason",
        )

    fun requireOnlyKnownKeys(
        entry: Map<*, *>,
        allowed: Set<String>,
        ctx: String,
    ) {
        val unknown =
            entry.keys
                .map { it?.toString() ?: "null" }
                .filter { it !in allowed }
                .sorted()
        if (unknown.isNotEmpty()) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx contains unknown field(s) $unknown",
            )
        }
    }

    fun parseCertificateBinding(
        entry: Map<*, *>,
        ctx: String,
    ): RetiredCertificateBinding {
        requireOnlyKnownKeys(entry, CERTIFICATE_KEYS, ctx)
        val fromAlgorithm = requireAlgorithm(entry, "fromAlgorithm", ctx)
        val toAlgorithm = requireAlgorithm(entry, "toAlgorithm", ctx)
        if (fromAlgorithm == toAlgorithm) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx migrates '$fromAlgorithm' to itself",
            )
        }
        return RetiredCertificateBinding(
            fromAlgorithm = fromAlgorithm,
            fromDigest = requireDigest(entry, "fromDigest", ctx),
            toAlgorithm = toAlgorithm,
            toDigest = requireDigest(entry, "toDigest", ctx),
            admissionSetDigest = requireDigest(entry, "admissionSetDigest", ctx),
            fromBaseSha = requireSha(entry, "fromBaseSha", ctx),
            reason = requireText(entry, "reason", ctx),
        )
    }

    fun requireDigest(
        entry: Map<*, *>,
        field: String,
        ctx: String,
    ): String {
        val value = requireText(entry, field, ctx)
        if (!DIGEST.matches(value)) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx.$field '$value' is not a 64-hex digest",
            )
        }
        return value
    }

    fun requireSha(
        entry: Map<*, *>,
        field: String,
        ctx: String,
    ): String {
        val value = requireText(entry, field, ctx)
        if (!COMMIT_SHA.matches(value)) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx.$field '$value' is not a 40-hex commit SHA",
            )
        }
        return value
    }

    fun requirePositiveInt(
        entry: Map<*, *>,
        field: String,
        ctx: String,
    ): Int {
        val raw = entry[field]
        val value =
            (raw as? Int)
                ?: throw GradleException(
                    "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx.$field must be an integer",
                )
        if (value <= 0) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx.$field must be positive, was $value",
            )
        }
        return value
    }

    fun requireText(
        entry: Map<*, *>,
        field: String,
        ctx: String,
    ): String =
        (entry[field] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx.$field is required and must be non-blank",
            )

    fun optionalText(
        entry: Map<*, *>,
        field: String,
    ): String? = (entry[field] as? String)?.trim()?.takeIf { it.isNotEmpty() }

    fun requireUniqueKeys(
        keys: List<String>,
        section: String,
        field: String,
    ) {
        val duplicates =
            keys
                .groupingBy { it }
                .eachCount()
                .filterValues { it > 1 }
                .keys
        if (duplicates.isNotEmpty()) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: duplicate $field ${duplicates.sorted()} in '$section'",
            )
        }
    }

    private fun requireAlgorithm(
        entry: Map<*, *>,
        field: String,
        ctx: String,
    ): String {
        val value = requireText(entry, field, ctx)
        if (value !in ALGORITHMS) {
            throw GradleException(
                "${MutationAuthorityRetirementLoader.FILE_NAME}: $ctx.$field '$value' is not a known algorithm " +
                    "(${ALGORITHMS.sorted().joinToString(", ")})",
            )
        }
        return value
    }
}
