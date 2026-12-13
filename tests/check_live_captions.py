"""Exercise the production caption coordinator on a deterministic host main loop."""

import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from check_analysis_job import ANDROID_FIXTURES
from check_text_boundaries import java_tools


ROOT = Path(__file__).resolve().parents[1]
SETTINGS_FIXTURE = {
    "android/provider/Settings.java": """
package android.provider;

import android.content.Context;

public class Settings {
    public static boolean overlayAllowed = true;
    public static boolean canDrawOverlays(Context context) { return overlayAllowed; }
}
""",
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", help="JDK home, overriding JAVA_HOME and PATH")
    args = parser.parse_args()
    try:
        javac, java = java_tools(args.jdk)
    except ValueError as error:
        parser.error(str(error))

    with TemporaryDirectory(prefix="serans-live-captions-") as temporary:
        work = Path(temporary)
        fixtures = []
        for name, contents in {**ANDROID_FIXTURES, **SETTINGS_FIXTURE}.items():
            source = work / name
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(contents.lstrip(), encoding="utf-8")
            fixtures.append(str(source))
        actual = ROOT / "src/local/seransate"
        classes = work / "classes"
        compile_result = subprocess.run([
            javac, "-encoding", "UTF-8", "--release", "8", "-d", str(classes),
            *fixtures, str(actual / "TextBoundaries.java"), str(actual / "LiveCaptions.java"),
            str(actual / "LocalizedFailure.java"),
            str(ROOT / "tests/LiveCaptionsSmoke.java"),
        ], timeout=30)
        if compile_result.returncode:
            return compile_result.returncode
        return subprocess.run([
            java, "-cp", str(classes), "local.seransate.LiveCaptionsSmoke",
        ], timeout=30).returncode


if __name__ == "__main__":
    raise SystemExit(main())
