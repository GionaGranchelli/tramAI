#!/usr/bin/env python3
"""Hermetic positive and negative tests for the publication signature verifier."""

from __future__ import annotations

import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).with_name("verify-published-signatures.py")
SIGNABLE_FILES = {
    "tramai-demo-0.7.0.pom": b"<project>demo</project>\n",
    "tramai-demo-0.7.0.module": b'{"formatVersion":"1.1"}\n',
    "tramai-demo-0.7.0.jar": b"temporary release jar contents\n",
    "tramai-demo-0.7.0-sources.jar": b"temporary source jar contents\n",
    "tramai-demo-0.7.0-javadoc.jar": b"temporary javadoc jar contents\n",
}


def run_gpg(home: Path, *arguments: str, input_text: str | None = None) -> str:
    result = subprocess.run(
        ["gpg", "--batch", "--no-tty", *arguments],
        env={**os.environ, "GNUPGHOME": str(home)},
        input=input_text,
        check=False,
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        raise AssertionError(f"GPG fixture command failed: {arguments!r}\n{result.stderr}")
    return result.stdout


def first_secret_fingerprint(home: Path) -> str:
    listing = run_gpg(home, "--with-colons", "--list-secret-keys")
    for line in listing.splitlines():
        fields = line.split(":")
        if fields[0] == "fpr":
            return fields[9].upper()
    raise AssertionError("fixture key generation produced no fingerprint")


class VerifyPublishedSignaturesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        if shutil.which("gpg") is None:
            raise RuntimeError("GnuPG is required to exercise release signature verification")
        cls.fixture_root = tempfile.TemporaryDirectory(prefix="tramai-signature-fixture-")
        cls.root = Path(cls.fixture_root.name)
        cls.signing_home = cls.root / "signing-home"
        cls.signing_home.mkdir(mode=0o700)
        run_gpg(
            cls.signing_home,
            "--pinentry-mode",
            "loopback",
            "--passphrase",
            "",
            "--quick-generate-key",
            "TramAI RC6 verifier fixture <fixture@example.invalid>",
            "rsa2048",
            "sign",
            "0",
        )
        cls.fingerprint = first_secret_fingerprint(cls.signing_home)
        cls.public_key = run_gpg(cls.signing_home, "--armor", "--export", cls.fingerprint)
        if not cls.public_key:
            raise AssertionError("fixture public key export was empty")

    @classmethod
    def tearDownClass(cls) -> None:
        subprocess.run(
            ["gpgconf", "--homedir", str(cls.signing_home), "--kill", "gpg-agent"],
            check=False,
            capture_output=True,
            text=True,
        )
        cls.fixture_root.cleanup()

    def setUp(self) -> None:
        self.case_root = Path(tempfile.mkdtemp(prefix="tramai-signature-case-", dir=self.root))
        self.repository = self.case_root / "maven-repository"
        self.module_dir = self.repository / "dev" / "tramai" / "tramai-demo" / "0.7.0"
        self.module_dir.mkdir(parents=True)
        artifact_paths: list[str] = []
        signatures: list[str] = []
        checksums: dict[str, str] = {}
        for name, content in SIGNABLE_FILES.items():
            artifact = self.module_dir / name
            artifact.write_bytes(content)
            relative = artifact.relative_to(self.repository).as_posix()
            artifact_paths.append(relative)
            checksums[relative] = f"sha256:{hashlib.sha256(content).hexdigest()}"
            signature = Path(f"{artifact}.asc")
            run_gpg(
                self.signing_home,
                "--pinentry-mode",
                "loopback",
                "--passphrase",
                "",
                "--local-user",
                self.fingerprint,
                "--armor",
                "--detach-sign",
                "--output",
                str(signature),
                str(artifact),
            )
            signatures.append(signature.relative_to(self.repository).as_posix())

        self.manifest = self.case_root / "bundle-manifest.json"
        self.manifest.write_text(
            json.dumps(
                {
                    "schemaVersion": "sovereign-runtime-release-bundle-v1",
                    "signaturesPresent": True,
                    "version": "0.7.0",
                    "modules": [
                        {
                            "groupId": "dev.tramai",
                            "artifactId": "tramai-demo",
                            "version": "0.7.0",
                            "artifactPaths": artifact_paths,
                            "signatures": signatures,
                            "checksums": checksums,
                        },
                    ],
                },
                indent=2,
            )
            + "\n",
            encoding="utf-8",
        )
        self.report = self.case_root / "signature-verification.json"
        self.environment = {
            **os.environ,
            "TRAMAI_SIGNING_PUBLIC_KEY": self.public_key,
            "TRAMAI_SIGNING_FINGERPRINT": self.fingerprint,
        }

    def tearDown(self) -> None:
        shutil.rmtree(self.case_root)

    def invoke(self) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [
                sys.executable,
                str(SCRIPT),
                "--repository",
                str(self.repository),
                "--manifest",
                str(self.manifest),
                "--report",
                str(self.report),
            ],
            env=self.environment,
            check=False,
            capture_output=True,
            text=True,
        )

    def test_valid_bundle_verifies_every_artifact_and_writes_digest_evidence(self) -> None:
        result = self.invoke()

        self.assertEqual(0, result.returncode, result.stderr)
        evidence = json.loads(self.report.read_text(encoding="utf-8"))
        self.assertEqual(self.fingerprint, evidence["expectedSigningFingerprint"])
        self.assertEqual(len(SIGNABLE_FILES), len(evidence["signatures"]))
        self.assertTrue(all(entry["signingFingerprint"] == self.fingerprint for entry in evidence["signatures"]))
        self.assertIn("Verified 5 detached signatures", result.stdout)
        self.assertNotIn("fixture@example.invalid", result.stdout + result.stderr)

    def test_tampered_artifact_fails_and_removes_stale_pass_report(self) -> None:
        self.report.write_text('{"stale":true}\n', encoding="utf-8")
        artifact = self.module_dir / "tramai-demo-0.7.0.jar"
        artifact.write_bytes(artifact.read_bytes() + b"tampered")

        result = self.invoke()

        self.assertNotEqual(0, result.returncode)
        self.assertIn("SHA-256 does not match bundle manifest", result.stderr)
        self.assertFalse(self.report.exists())

    def test_tampered_artifact_with_updated_manifest_digest_fails_signature(self) -> None:
        artifact = self.module_dir / "tramai-demo-0.7.0.jar"
        tampered_content = artifact.read_bytes() + b"tampered"
        artifact.write_bytes(tampered_content)
        manifest = json.loads(self.manifest.read_text(encoding="utf-8"))
        artifact_rel = artifact.relative_to(self.repository).as_posix()
        manifest["modules"][0]["checksums"][artifact_rel] = (
            f"sha256:{hashlib.sha256(tampered_content).hexdigest()}"
        )
        self.manifest.write_text(json.dumps(manifest), encoding="utf-8")

        result = self.invoke()

        self.assertNotEqual(0, result.returncode)
        self.assertIn("Invalid detached signature: tramai-demo-0.7.0.jar.asc", result.stderr)
        self.assertFalse(self.report.exists())

    def test_invalid_detached_signature_fails_closed(self) -> None:
        signature = self.module_dir / "tramai-demo-0.7.0.module.asc"
        signature.write_text("not an OpenPGP signature\n", encoding="utf-8")

        result = self.invoke()

        self.assertNotEqual(0, result.returncode)
        self.assertIn("Invalid detached signature", result.stderr)
        self.assertFalse(self.report.exists())

    def test_unexpected_signer_fingerprint_fails_closed(self) -> None:
        self.environment["TRAMAI_SIGNING_FINGERPRINT"] = "0" * len(self.fingerprint)

        result = self.invoke()

        self.assertNotEqual(0, result.returncode)
        self.assertIn("does not match the expected signing fingerprint", result.stderr)
        self.assertFalse(self.report.exists())

    def test_missing_signature_for_declared_artifact_fails_closed(self) -> None:
        signature = self.module_dir / "tramai-demo-0.7.0.pom.asc"
        signature.unlink()

        result = self.invoke()

        self.assertNotEqual(0, result.returncode)
        self.assertIn("Missing detached signature listed for artifact", result.stderr)
        self.assertFalse(self.report.exists())


if __name__ == "__main__":
    unittest.main(verbosity=2)
