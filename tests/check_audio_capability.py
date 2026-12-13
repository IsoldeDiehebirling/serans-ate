"""Run the JVM smoke test for local audio capability and fallback eligibility."""

import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from check_text_boundaries import java_tools


ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", help="JDK home, overriding JAVA_HOME and PATH")
    args = parser.parse_args()
    try:
        javac, java = java_tools(args.jdk)
    except ValueError as error:
        parser.error(str(error))
    with TemporaryDirectory(prefix="serans-audio-capability-") as classes:
        compiled = subprocess.run([
            javac, "-encoding", "UTF-8", "--release", "8", "-d", classes,
            str(ROOT / "src/local/seransate/AudioCapability.java"),
            str(ROOT / "tests/AudioCapabilitySmoke.java"),
        ], timeout=30)
        if compiled.returncode:
            return compiled.returncode
        return subprocess.run([java, "-cp", classes, "local.seransate.AudioCapabilitySmoke"], timeout=30).returncode


if __name__ == "__main__":
    raise SystemExit(main())
