"""Run the standalone Java regression suite for UTF-16 truncation."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory


ROOT = Path(__file__).resolve().parents[1]


def java_tools(jdk):
    configured = jdk or os.environ.get("JAVA_HOME")
    if configured:
        bin_dir = Path(configured) / "bin"
        paths = [shutil.which(tool, path=str(bin_dir)) for tool in ("javac", "java")]
    else:
        paths = [shutil.which(tool) for tool in ("javac", "java")]
    if any(path is None for path in paths):
        raise ValueError("JDK compiler and runtime not found. Pass --jdk or set JAVA_HOME.")
    return paths


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", help="JDK home, overriding JAVA_HOME and PATH")
    args = parser.parse_args()
    try:
        javac, java = java_tools(args.jdk)
    except ValueError as error:
        parser.error(str(error))

    with TemporaryDirectory(prefix="serans-text-boundaries-") as classes:
        compile_result = subprocess.run([
            javac, "-encoding", "UTF-8", "--release", "8", "-d", classes,
            str(ROOT / "src/local/seransate/TextBoundaries.java"),
            str(ROOT / "tests/TextBoundariesSmoke.java"),
        ])
        if compile_result.returncode:
            return compile_result.returncode
        return subprocess.run([
            java, "-cp", classes, "local.seransate.TextBoundariesSmoke",
        ]).returncode


if __name__ == "__main__":
    raise SystemExit(main())
