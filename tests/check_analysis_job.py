"""Exercise the real AnalysisJob with a deterministic Linux/Windows host main-loop fixture."""

import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from check_text_boundaries import java_tools


ROOT = Path(__file__).resolve().parents[1]

ANDROID_FIXTURES = {
    "android/content/Context.java": """
package android.content;

public class Context {
    public Context getApplicationContext() { return this; }
    public String getString(int id) { return "request unavailable"; }
    public String getString(int id, Object... args) { return getString(id); }
}
""",
    "android/os/Looper.java": """
package android.os;

public class Looper {
    public static Looper getMainLooper() { return new Looper(); }
}
""",
    "android/os/Handler.java": """
package android.os;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

public class Handler {
    private static final LinkedBlockingQueue<Runnable> MAIN = new LinkedBlockingQueue<>();

    public Handler(Looper looper) {}

    public boolean post(Runnable delivery) { return MAIN.add(delivery); }

    public static Runnable takeDelivery() throws InterruptedException {
        Runnable delivery = MAIN.poll(5, TimeUnit.SECONDS);
        if (delivery == null) throw new AssertionError("No main-loop delivery was posted");
        return delivery;
    }
}
""",
    "android/util/Log.java": """
package android.util;

public class Log {
    public static int w(String tag, String message) { return 0; }
    public static int w(String tag, String message, Throwable error) { return 0; }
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

    with TemporaryDirectory(prefix="serans-analysis-job-") as temporary:
        work = Path(temporary)
        fixtures = []
        for name, contents in ANDROID_FIXTURES.items():
            source = work / name
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(contents.lstrip(), encoding="utf-8")
            fixtures.append(str(source))
        actual = ROOT / "src/local/seransate"
        classes = work / "classes"
        compile_result = subprocess.run([
            javac, "-encoding", "UTF-8", "--release", "8", "-d", str(classes),
            *fixtures, str(actual / "CompletionGate.java"), str(actual / "AnalysisJob.java"),
            str(actual / "LocalizedFailure.java"),
            str(ROOT / "tests/AnalysisJobSmoke.java"),
        ], timeout=30)
        if compile_result.returncode:
            return compile_result.returncode
        return subprocess.run([
            java, "-cp", str(classes), "local.seransate.AnalysisJobSmoke",
        ], timeout=30).returncode


if __name__ == "__main__":
    raise SystemExit(main())
