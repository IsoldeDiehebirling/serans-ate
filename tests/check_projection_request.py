"""Run the deterministic MediaProjection request handoff regression test."""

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

    with TemporaryDirectory(prefix="serans-projection-request-") as classes:
        compile_test = subprocess.run([
            javac, "-encoding", "UTF-8", "--release", "8", "-d", classes,
            str(ROOT / "src/local/seransate/ProjectionRequestGate.java"),
            str(ROOT / "tests/ProjectionRequestGateSmoke.java"),
        ])
        if compile_test.returncode:
            return compile_test.returncode
        return subprocess.run([java, "-cp", classes, "local.seransate.ProjectionRequestGateSmoke"]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
