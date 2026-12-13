"""Run the floating entrance gesture and settings compatibility smoke tests."""

import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from check_text_boundaries import java_tools


ROOT = Path(__file__).resolve().parents[1]
PREFERENCES_FIXTURE = """\
package android.content;

public interface SharedPreferences {
    String getString(String key, String fallback);
    boolean getBoolean(String key, boolean fallback);
    Editor edit();

    interface Editor {
        Editor putString(String key, String value);
        Editor putBoolean(String key, boolean value);
        void apply();
    }
}
"""


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jdk", help="JDK home, overriding JAVA_HOME and PATH")
    args = parser.parse_args()
    try:
        javac, java = java_tools(args.jdk)
    except ValueError as error:
        parser.error(str(error))

    with TemporaryDirectory(prefix="serans-entrance-") as temporary:
        work = Path(temporary)
        fixture = work / "android/content/SharedPreferences.java"
        fixture.parent.mkdir(parents=True)
        fixture.write_text(PREFERENCES_FIXTURE, encoding="utf-8")
        classes = work / "classes"
        actual = ROOT / "src/local/seransate"
        smoke_tests = ("EntranceGestureSmoke", "OverlayEntranceSmoke")
        result = subprocess.run([
            javac, "-encoding", "UTF-8", "--release", "8", "-d", str(classes),
            str(fixture), str(actual / "EntranceGesture.java"), str(actual / "OverlayEntrance.java"),
            *(str(ROOT / f"tests/{test}.java") for test in smoke_tests),
        ], timeout=30)
        if result.returncode:
            return result.returncode
        for test in smoke_tests:
            result = subprocess.run([java, "-cp", str(classes), "local.seransate." + test], timeout=30)
            if result.returncode:
                return result.returncode
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
