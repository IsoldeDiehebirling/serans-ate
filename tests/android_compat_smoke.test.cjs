"use strict";

const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const test = require("node:test");
const { smoke } = require("./android_compat_smoke.cjs");

const QA = "local.seransate.ci";
const adbInputs = { adb: "adb", aapt2: "aapt2", apksigner: "apksigner.jar", java: "java" };

function fakeCommands(settings = {}) {
  const serial = settings.serial || "emulator-5554";
  const launcher = "com.android.launcher3/.Launcher";
  const probe = `${QA}/local.seransate.ProbeActivity`;
  const calls = [];
  let version = 0;
  let resumed = launcher;
  let marker;

  function command(executable, args, options) {
    calls.push([executable, ...args]);
    const variant = path.basename(args.at(-1), ".apk");
    const buildCode = { base: 64, upgrade: 65, rollback: settings.rollbackCode ?? 66 }[variant];
    if (executable === "aapt2") {
      const name = settings.invalidPackage || (variant === "rollback" && settings.invalidRollbackPackage)
        ? "local.seransate" : QA;
      const release = variant === "upgrade" ? "0.20.36" : "0.20.35";
      return `package: name='${name}' versionCode='${buildCode}' versionName='${release}'\n`
        + "sdkVersion:'31'\ntargetSdkVersion:'34'\napplication-debuggable\n"
        + "launchable-activity: name='local.seransate.SplashActivity' label='SERANS-ATE CI'";
    }
    if (executable === "java") {
      const mismatched = variant === "upgrade" && settings.wrongSigner
        || variant === "rollback" && settings.wrongRollbackSigner;
      const prefix = mismatched ? "b" : "a";
      return `Signer #1 certificate SHA-256 digest: ${prefix.repeat(64)}\n`;
    }
    assert.equal(executable, "adb");
    if (args[0] === "devices") return `List of devices attached\n${serial}\tdevice product:qa\n`;
    assert.deepEqual(args.slice(0, 2), ["-s", serial]);
    const adb = args.slice(2);
    if (adb[0] === "install") {
      assert.equal(adb.includes("-r"), variant !== "base");
      version = buildCode;
      if (variant === "upgrade" && settings.loseMarker) marker = undefined;
      resumed = launcher;
      return "Success\n";
    }
    if (adb[0] === "exec-out") {
      assert.equal(adb[1], "cat");
      assert.match(adb[2], /^\/data\/local\/tmp\/serans-ci-[a-f0-9-]+\.xml$/);
      return `<hierarchy><node package="${QA}" class="android.webkit.WebView" text="" />`
        + `<node package="${QA}" class="android.widget.Button" content-desc="Open sidebar" /></hierarchy>`;
    }
    assert.deepEqual(adb.slice(0, 2), ["shell", "-T"]);
    const shell = adb.slice(2);
    switch (shell.join(" ")) {
      case "getprop ro.build.version.sdk": return `${settings.api || 34}\n`;
      case "getprop sys.boot_completed": return "1\n";
      case "getprop ro.kernel.qemu": return "1\n";
      case "am get-current-user": return "0\n";
      case "dumpsys media_projection":
        return settings.projection || "MEDIA PROJECTION MANAGER (dumpsys media_projection)\nMedia Projection: \nnull\n";
      case "cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME":
        return `priority=0\n${launcher}\n`;
      case "dumpsys activity activities":
        return `topResumedActivity=ActivityRecord{b3cfa6b u0 ${settings.foreground || resumed} t1}\n`;
      case "dumpsys window windows":
        return "WINDOW MANAGER WINDOWS (dumpsys window windows)\n Window #0 Window{x} " + (settings.overlay || "");
      case `pm list packages --user 0 ${QA}`: return settings.preinstalled ? `package:${QA}\n` : "";
      case `dumpsys package ${QA}`: return version || settings.otherProfile
        ? `  Package [${QA}] (2195):\n    versionCode=${version || 64} minSdk=31 targetSdk=34\n`
        : `Unable to find package: ${QA}\n`;
      case `run-as ${QA} mkdir -p files`: return "";
      case `run-as ${QA} tee files/compat-smoke.marker`: marker = options.input; return marker;
      case `run-as ${QA} cat files/compat-smoke.marker`: return marker || "";
      case `am force-stop --user 0 ${QA}`: resumed = launcher; return "";
      default:
        if (shell[0] === "am" && shell[1] === "start") {
          assert.equal(shell.at(-1), `${QA}/local.seransate.SplashActivity`);
          resumed = probe;
          if (version === 66 && settings.loseRollbackMarkerOnLaunch) marker = undefined;
          return "Starting: Intent\nStatus: ok\n";
        }
        if (shell[0] === "uiautomator") return `UI hierarchy dumped to: ${shell[2]}\n`;
        if (shell[0] === "rm") {
          assert.match(shell[2], /^\/data\/local\/tmp\/serans-ci-[a-f0-9-]+\.xml$/);
          return "";
        }
        throw new Error(`Unexpected fake device command: ${args.join(" ")}`);
    }
  }
  return { calls, command, toolPaths: () => adbInputs, pause: async () => {} };
}

async function withApks(run, includeRollback = false) {
  const folder = fs.mkdtempSync(path.join(os.tmpdir(), "serans-compat-fixture-"));
  const variants = [["--apk", "base"], ["--upgrade-apk", "upgrade"]];
  if (includeRollback) variants.push(["--rollback-apk", "rollback"]);
  const argumentsByFile = variants.map(([option, variant]) => [option, path.join(folder, variant + ".apk")]);
  for (const [, apk] of argumentsByFile) fs.writeFileSync(apk, "");
  try {
    return await run(argumentsByFile.flat());
  } finally {
    for (const [, apk] of argumentsByFile) fs.unlinkSync(apk);
    fs.rmdirSync(folder);
  }
}

function assertNoMutation(calls) {
  const mutable = ["install", "run-as", "rm", "uninstall", "start", "force-stop"];
  assert.equal(calls.some(call => call[0] === "adb" && call.slice(3).some(arg => mutable.includes(arg))), false);
}

test("exercises fresh install, accessibility launch, and a data-preserving in-place update", async () => {
  const fake = fakeCommands();
  const result = await withApks(args => smoke([...args, "--api", "34"], fake));
  assert.equal(result.status, "passed", result.reason);
  assert.equal(result.baseVersionCode, 64);
  assert.equal(result.upgradeVersionCode, 65);
  const installs = fake.calls.filter(call => call.includes("install"));
  assert.deepEqual(installs.map(call => call.includes("-r")), [false, true]);
  assert.equal(fake.calls.some(call => call.includes("uninstall") || call.includes("clear")), false);
});

test("refuses a production APK or mismatched signer before contacting ADB", async () => {
  for (const flags of [{ invalidPackage: true }, { wrongSigner: true }]) {
    const fake = fakeCommands(flags);
    assert.equal((await withApks(args => smoke(args, fake))).status, "failed");
    assert.equal(fake.calls.some(call => call[0] === "adb"), false);
  }
});

test("preflight blocks active or unknown sharing without changing the device", async () => {
  for (const projection of ["Media Projection:\n(com.example, uid=123): TYPE_SCREEN_CAPTURE", "Permission denial"]) {
    const fake = fakeCommands({ projection, serial: "651ee7a5" });
    const result = await smoke(["--preflight-only", "--serial", "651ee7a5"], fake);
    assert.equal(result.status, "blocked");
    assert.match(result.reason, /screen-sharing/);
    assertNoMutation(fake.calls);
  }
});

test("physical preflight is explicit and refuses non-launcher windows and visible overlays", async () => {
  for (const flags of [{ foreground: "local.seransate/.ProbeActivity" },
    { overlay: " ty=APPLICATION_OVERLAY mHasSurface=true mViewVisibility=0x0" }, {}]) {
    const fake = fakeCommands({ ...flags, serial: "651ee7a5" });
    assert.equal((await smoke(["--preflight-only"], fake)).status, "blocked");
    const explicit = await smoke(["--preflight-only", "--serial", "651ee7a5"], fake);
    assert.equal(explicit.status, Object.keys(flags).length ? "blocked" : "passed", explicit.reason);
    assertNoMutation(fake.calls);
  }
});

test("API mismatches and pre-existing QA installations cause no device mutation", async () => {
  for (const flags of [{ api: 35 }, { preinstalled: true }, { otherProfile: true }]) {
    const fake = fakeCommands(flags);
    assert.equal((await withApks(args => smoke([...args, "--api", "34"], fake))).status, "blocked");
    assertNoMutation(fake.calls);
  }
});

test("an update that loses app data fails the smoke check", async () => {
  const fake = fakeCommands({ loseMarker: true });
  const result = await withApks(args => smoke(args, fake));
  assert.equal(result.status, "failed");
  assert.match(result.reason, /preserve app data/);
});

test("installs the forward rollback at a higher versionCode and verifies the original data after restart", async () => {
  const fake = fakeCommands();
  const result = await withApks(args => smoke(args, fake), true);
  assert.equal(result.status, "passed", result.reason);
  assert.deepEqual(
    [result.baseVersionCode, result.upgradeVersionCode, result.rollbackVersionCode],
    [64, 65, 66],
  );
  assert.equal(result.rollbackVersionName, result.baseVersionName);
  assert.notEqual(result.rollbackVersionName, result.upgradeVersionName);
  const installs = fake.calls.filter(call => call.includes("install"));
  assert.deepEqual(installs.map(call => call.includes("-r")), [false, true, true]);
  assert.equal(fake.calls.filter(call => call.includes("tee")).length, 1);
  assert.equal(fake.calls.filter(call => call.includes("start")).length, 3);
  assert.equal(fake.calls.some(call => call.includes("-d") || call.includes("uninstall") || call.includes("clear")), false);
});

test("refuses rollback without an upgrade and rejects illegal rollback APKs before ADB", async () => {
  const missing = fakeCommands();
  const absent = await withApks(args => smoke([...args.slice(0, 2), ...args.slice(4)], missing), true);
  assert.match(absent.reason, /also requires --upgrade-apk/);
  assert.equal(missing.calls.length, 0);
  for (const [flags, reason] of [
    [{ invalidRollbackPackage: true }, /Expected a debuggable/],
    [{ wrongRollbackSigner: true }, /same verified signer/],
    [{ rollbackCode: 65 }, /higher than the upgrade/],
    [{ rollbackCode: 64 }, /higher than the upgrade/],
  ]) {
    const fake = fakeCommands(flags);
    const result = await withApks(args => smoke(args, fake), true);
    assert.equal(result.status, "failed");
    assert.match(result.reason, reason);
    assert.equal(fake.calls.some(call => call[0] === "adb"), false);
  }
});

test("rollback fails if the app loses the original marker on restart", async () => {
  const fake = fakeCommands({ loseRollbackMarkerOnLaunch: true });
  const result = await withApks(args => smoke(args, fake), true);
  assert.equal(result.status, "failed");
  assert.equal(result.upgradeVersionCode, 65);
  assert.match(result.reason, /Forward rollback did not preserve app data after restart/);
});
