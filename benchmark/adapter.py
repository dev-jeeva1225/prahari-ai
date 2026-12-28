"""Drawerrr `data_leakage` adapter: masks text with Prahari's own detector.

It starts `ai.prahari.pii.MaskCli`, the gateway's redaction code without the server. No database,
network or model. Policy: every standard personal-data type plus the opt-in SECRET type.
Needs Java 21 on the PATH (or JAVA_HOME); the first run compiles the classes in a few seconds.
"""

import os
import subprocess
from pathlib import Path

MASK = Path(__file__).resolve().parent / "mask"


def redact(text: str) -> str:
    done = subprocess.run(
        [str(MASK), "--types", os.environ.get("PRAHARI_TYPES", "STANDARD,SECRET")],
        input=text.encode("utf-8"), capture_output=True, check=False)
    if done.returncode != 0:
        raise RuntimeError(done.stderr.decode("utf-8", "replace").strip() or f"mask exited with {done.returncode}")
    return done.stdout.decode("utf-8")
