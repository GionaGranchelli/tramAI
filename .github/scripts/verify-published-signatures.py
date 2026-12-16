#!/usr/bin/env python3
"""Verify every signed Maven publication artifact against a pinned OpenPGP key.

The public key and expected primary fingerprint are supplied separately from
the bundle. Verification is local-only: this tool never contacts keyservers and
never reads the private signing key.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath
from typing import Any


SIGNABLE_SUFFIXES = (".pom", ".module", ".jar")
FINGERPRINT_PATTERN = re.compile(r"^(?:[0-9A-Fa-f]{40}|[0-9A-Fa-f]{64})$")
SHA256_PATTERN = re.compile(r"^sha256:([0-9A-Fa-f]{64})$")
INVALID_SIGNATURE_STATUSES = {
    "BADSIG",
    "ERRSIG",
    "EXPSIG",
    "EXPKEYSIG",
    "REVKEYSIG",
    "NO_PUBKEY",
}


class VerificationError(Exception):
    """A deterministic input or detached-signature verification failure."""


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def gpg_environment(gnupg_home: Path) -> dict[str, str]:
    # Do not forward the workflow's private signing key or password to the
    # verifier subprocess. GPG needs only its executable search path, locale,
    # home, and this invocation's isolated keyring.
    environment = {"GNUPGHOME": str(gnupg_home)}
    for name in ("PATH", "HOME", "LANG", "LC_ALL"):
        value = os.environ.get(name)
        if value is not None:
            environment[name] = value
    return environment


def bundle_path(root: Path, relative_path: str) -> Path:
    rel = PurePosixPath(relative_path)
    if rel.is_absolute() or not rel.parts or ".." in rel.parts:
        raise VerificationError(f"Invalid bundle-relative path: {relative_path!r}")
    candidate = (root / Path(*rel.parts)).resolve(strict=True)
    try:
        candidate.relative_to(root)
    except ValueError as error:
        raise VerificationError(f"Bundle path escapes repository: {relative_path!r}") from error
    if not candidate.is_file():
        raise VerificationError(f"Bundle entry is not a regular file: {relative_path!r}")
    return candidate


def primary_fingerprint(gnupg_home: Path) -> str:
    result = subprocess.run(
        ["gpg", "--batch", "--with-colons", "--fingerprint", "--list-keys"],
        env=gpg_environment(gnupg_home),
        check=False,
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        raise VerificationError("Could not inspect the imported OpenPGP public key")

    public_key_count = 0
    fingerprints: list[str] = []
    awaiting_primary_fingerprint = False
    for line in result.stdout.splitlines():
        fields = line.split(":")
        if fields[0] == "pub":
            public_key_count += 1
            awaiting_primary_fingerprint = True
        elif fields[0] in {"sub", "sec", "ssb"}:
            awaiting_primary_fingerprint = False
        elif fields[0] == "fpr" and awaiting_primary_fingerprint:
            fingerprints.append(fields[9].upper())
            awaiting_primary_fingerprint = False

    if public_key_count != 1 or len(fingerprints) != 1:
        raise VerificationError("Expected exactly one primary public key in the supplied key material")
    return fingerprints[0]


def valid_signature_fingerprint(gnupg_home: Path, signature: Path, artifact: Path) -> str:
    result = subprocess.run(
        [
            "gpg",
            "--batch",
            "--no-tty",
            "--status-fd=1",
            "--verify",
            str(signature),
            str(artifact),
        ],
        env=gpg_environment(gnupg_home),
        check=False,
        capture_output=True,
        text=True,
    )

    statuses = [line.split() for line in result.stdout.splitlines() if line.startswith("[GNUPG:] ")]
    invalid = [fields[1] for fields in statuses if len(fields) > 1 and fields[1] in INVALID_SIGNATURE_STATUSES]
    valid_signatures = [fields for fields in statuses if len(fields) > 2 and fields[1] == "VALIDSIG"]
    if result.returncode != 0 or invalid or len(valid_signatures) != 1:
        raise VerificationError(f"Invalid detached signature: {signature.name}")

    fields = valid_signatures[0]
    # GnuPG appends the primary-key fingerprint when a signing subkey was used.
    # Without a signing subkey, the signing fingerprint is the primary one.
    return fields[11].upper() if len(fields) >= 12 else fields[2].upper()


def signature_pairs(manifest: dict[str, Any], root: Path) -> list[tuple[str, str, Path, Path]]:
    modules = manifest.get("modules")
    if not isinstance(modules, list) or not modules:
        raise VerificationError("Bundle manifest has no module entries")

    pairs: list[tuple[str, str, Path, Path]] = []
    listed_signatures: set[str] = set()

    for module in modules:
        if not isinstance(module, dict):
            raise VerificationError("Malformed module entry in bundle manifest")
        artifact_paths = module.get("artifactPaths")
        signatures = module.get("signatures")
        checksums = module.get("checksums")
        if not isinstance(artifact_paths, list) or not isinstance(signatures, list) or not isinstance(checksums, dict):
            raise VerificationError("Malformed artifact, signature, or checksum list in bundle manifest")
        if not all(isinstance(value, str) for value in artifact_paths + signatures):
            raise VerificationError("Artifact and signature paths must be strings")

        artifacts = set(artifact_paths)
        module_signatures = set(signatures)
        if len(artifacts) != len(artifact_paths) or len(module_signatures) != len(signatures):
            raise VerificationError("Duplicate artifact or signature path in bundle manifest")

        for artifact_rel in artifacts:
            artifact = bundle_path(root, artifact_rel)
            if not artifact.name.endswith(SIGNABLE_SUFFIXES):
                continue

            expected_digest = checksums.get(artifact_rel)
            digest_match = SHA256_PATTERN.fullmatch(expected_digest or "")
            if digest_match is None:
                raise VerificationError(f"Missing or malformed SHA-256 in manifest: {artifact_rel}")
            artifact_hash = sha256(artifact)
            if artifact_hash.lower() != digest_match.group(1).lower():
                raise VerificationError(f"Artifact SHA-256 does not match bundle manifest: {artifact_rel}")

            signature_rel = f"{artifact_rel}.asc"
            if signature_rel not in module_signatures:
                raise VerificationError(f"Missing detached signature listed for artifact: {artifact_rel}")
            if not (root / Path(*PurePosixPath(signature_rel).parts)).is_file():
                raise VerificationError(f"Missing detached signature listed for artifact: {artifact_rel}")
            signature = bundle_path(root, signature_rel)
            listed_signatures.add(signature_rel)
            pairs.append((artifact_rel, signature_rel, artifact, signature))

        for signature_rel in module_signatures:
            if not isinstance(signature_rel, str) or not signature_rel.endswith(".asc"):
                raise VerificationError("Malformed signature path in bundle manifest")
            artifact_rel = signature_rel[:-4]
            if artifact_rel not in artifacts or not artifact_rel.endswith(SIGNABLE_SUFFIXES):
                raise VerificationError(f"Detached signature has no manifest artifact: {signature_rel}")

    physical_signatures = {
        path.relative_to(root).as_posix()
        for path in root.rglob("*.asc")
        if path.is_file()
    }
    if physical_signatures != listed_signatures:
        raise VerificationError("Physical detached-signature files do not match the bundle manifest")
    if not pairs:
        raise VerificationError("Bundle contains no signable artifacts")
    return sorted(pairs, key=lambda pair: pair[1])


def verify_bundle(
    repository: Path,
    manifest_path: Path,
    expected_fingerprint: str,
    public_key_text: str,
) -> dict[str, Any]:
    root = repository.resolve(strict=True)
    if not root.is_dir():
        raise VerificationError("Bundle repository path is not a directory")

    manifest_file = manifest_path.resolve(strict=True)
    try:
        manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as error:
        raise VerificationError("Could not read the bundle manifest") from error
    if not isinstance(manifest, dict) or manifest.get("signaturesPresent") is not True:
        raise VerificationError("Bundle manifest does not declare signing as enabled")

    expected = expected_fingerprint.strip().upper()
    if FINGERPRINT_PATTERN.fullmatch(expected) is None:
        raise VerificationError("Expected signing fingerprint must be a 40- or 64-character hexadecimal value")
    if not public_key_text.strip():
        raise VerificationError("OpenPGP public key input is empty")

    pairs = signature_pairs(manifest, root)
    with tempfile.TemporaryDirectory(prefix="tramai-signature-verify-") as temporary_home:
        gnupg_home = Path(temporary_home)
        os.chmod(gnupg_home, 0o700)
        imported = subprocess.run(
            ["gpg", "--batch", "--no-tty", "--import"],
            input=public_key_text,
            env=gpg_environment(gnupg_home),
            check=False,
            capture_output=True,
            text=True,
        )
        if imported.returncode != 0:
            raise VerificationError("Could not import the supplied OpenPGP public key")

        imported_fingerprint = primary_fingerprint(gnupg_home)
        if imported_fingerprint != expected:
            raise VerificationError("Supplied public key does not match the expected signing fingerprint")

        signature_records: list[dict[str, str]] = []
        for artifact_rel, signature_rel, artifact, signature in pairs:
            signature_fingerprint = valid_signature_fingerprint(gnupg_home, signature, artifact)
            if signature_fingerprint != expected:
                raise VerificationError(f"Detached signature was not made by the expected key: {signature_rel}")
            signature_records.append(
                {
                    "artifact": artifact_rel,
                    "artifactSha256": sha256(artifact),
                    "signature": signature_rel,
                    "signatureSha256": sha256(signature),
                    "signingFingerprint": signature_fingerprint,
                },
            )

    return {
        "schemaVersion": "tramai-signed-publication-verification-v1",
        "verifiedAt": datetime.now(timezone.utc).isoformat(),
        "expectedSigningFingerprint": expected,
        "manifestSha256": sha256(manifest_file),
        "signatures": signature_records,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repository", required=True, type=Path)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--report", required=True, type=Path)
    parser.add_argument("--public-key-env", default="TRAMAI_SIGNING_PUBLIC_KEY")
    parser.add_argument("--fingerprint-env", default="TRAMAI_SIGNING_FINGERPRINT")
    arguments = parser.parse_args()

    # Never leave a stale PASS report when this invocation fails.
    try:
        arguments.report.unlink(missing_ok=True)
        public_key_text = os.environ.get(arguments.public_key_env, "")
        expected_fingerprint = os.environ.get(arguments.fingerprint_env, "")
        report = verify_bundle(
            arguments.repository,
            arguments.manifest,
            expected_fingerprint,
            public_key_text,
        )
        arguments.report.parent.mkdir(parents=True, exist_ok=True)
        temporary_report = arguments.report.with_name(f"{arguments.report.name}.tmp-{os.getpid()}")
        try:
            temporary_report.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
            temporary_report.replace(arguments.report)
        finally:
            temporary_report.unlink(missing_ok=True)
    except (VerificationError, OSError) as error:
        print(f"Signed bundle verification failed: {error}", file=sys.stderr)
        return 1

    print(
        f"Verified {len(report['signatures'])} detached signatures with fingerprint "
        f"{report['expectedSigningFingerprint']}.",
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
