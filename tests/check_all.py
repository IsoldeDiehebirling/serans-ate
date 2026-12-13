"""Run the repository regression checks."""

import argparse
import os
from pathlib import Path
import subprocess
import sys


CHECKS = (
    ("Bridge contract", "check_bridge_contract.py"),
    ("Native locale resources", "check_native_resources.py"),
    ("Constant collisions", "check_constant_collisions.py"),
    ("Text boundaries", "check_text_boundaries.py"),
    ("Analysis terminal delivery", "check_analysis_job.py"),
    ("Live caption delivery", "check_live_captions.py"),
    ("Screen-sharing request handoff", "check_projection_request.py"),
    ("Floating entrance gestures and settings", "check_overlay_entrance.py"),
    ("Audio capability and microphone offer", "check_audio_capability.py"),
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", type=Path, help="JDK directory for the Java regression test")
    args = parser.parse_args()
    environment = os.environ.copy()
    if args.jdk:
        environment["JAVA_HOME"] = str(args.jdk.resolve())
    tests = Path(__file__).resolve().parent

    failures = []
    for label, script in CHECKS:
        print(f"\n=== {label} ===", flush=True)
        completed = subprocess.run([sys.executable, str(tests / script)], env=environment, check=False)
        if completed.returncode:
            failures.append(f"{label} ({completed.returncode})")

    if failures:
        print("\nChecks failed: " + ", ".join(failures), file=sys.stderr)
        return 1
    print(f"\nAll {len(CHECKS)} checks passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
