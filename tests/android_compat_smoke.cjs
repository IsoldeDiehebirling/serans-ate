"use strict";

const { spawnSync } = require("node:child_process");
const { randomUUID } = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");
const { parseArgs } = require("node:util");
const { setTimeout: delay } = require("node:timers/promises");

const QA_PACKAGE = "local.seransate.ci";
const QA_LAUNCHER = "local.seransate.SplashActivity";
const QA_ACTIVITY = "local.seransate.ProbeActivity";
const API_LEVELS = [31, 33, 34, 35];
const EXE = process.platform === "win32" ? ".exe" : "";

class Blocked extends Error {}

function parseOptions(args) {
  const fields = ["sdk", "adb", "aapt2", "apksigner", "serial", "api", "apk", "upgrade-apk", "rollback-apk",
    "evidence"];
  return parseArgs({
    args,
    options: {
      ...Object.fromEntries(fields.map(name => [name, { type: "string" }])),
      "preflight-only": { type: "boolean" },
    },
  }).values;
}

function optionalFile(filename) {
  return filename && fs.existsSync(filename) && fs.statSync(filename).isFile();
}

function requireFile(filename, label) {
  if (!optionalFile(filename)) throw new Error(`${label} file is missing: ${filename || "(unspecified)"}`);
  return path.resolve(filename);
}

function toolPaths(options, env = process.env) {
  const sdk = options.sdk || env.ANDROID_HOME || env.ANDROID_SDK_ROOT;
  const buildTools = sdk && [path.join(sdk, "build-tools", "34.0.0"), path.join(sdk, "android-14")]
    .find(dir => optionalFile(path.join(dir, "aapt2" + EXE)));
  const adb = options.adb ? requireFile(options.adb, "ADB") : sdk
    ? requireFile(path.join(sdk, "platform-tools", "adb" + EXE), "ADB") : "adb";
  if (options["preflight-only"]) return { adb };
  const aapt2 = requireFile(options.aapt2 || (buildTools && path.join(buildTools, "aapt2" + EXE)), "AAPT2");
  const apksigner = requireFile(options.apksigner || (buildTools && path.join(buildTools, "lib", "apksigner.jar")),
    "apksigner JAR");
  if (path.extname(apksigner).toLowerCase() !== ".jar") throw new Error("--apksigner expects apksigner.jar");
  const java = env.JAVA_HOME ? requireFile(path.join(env.JAVA_HOME, "bin", "java" + EXE), "Java") : "java";
  return { adb, aapt2, apksigner, java };
}

function invoke(executable, args, { input, timeout = 20000 } = {}) {
  const result = spawnSync(executable, args, {
    input, encoding: "utf8", timeout, maxBuffer: 8 * 1024 * 1024, windowsHide: true,
  });
  if (result.error) throw new Error(`${path.basename(executable)}: ${result.error.message}`);
  if (result.status !== 0) {
    throw new Error(`${path.basename(executable)} ${args.slice(0, 3).join(" ")} exited ${result.status}`);
  }
  return result.stdout;
}

function selectDevice(options, tools, command) {
  const devices = command(tools.adb, ["devices", "-l"]).split(/\r?\n/)
    .map(line => /^([A-Za-z0-9_.:-]+)\s+device(?:\s|$)/.exec(line))
    .filter(Boolean).map(match => match[1]);
  if (options.serial) {
    if (!/^[A-Za-z0-9_.:-]+$/.test(options.serial)) throw new Error("Invalid ADB serial");
    if (!devices.includes(options.serial)) throw new Blocked("The requested device is not connected and authorized");
    return options.serial;
  }
  if (devices.length !== 1 || !/^emulator-\d+$/.test(devices[0])) {
    throw new Blocked("Pass --serial explicitly for physical devices or when multiple devices are connected");
  }
  return devices[0];
}

function inspectApk(filename, tools, command) {
  const file = requireFile(filename, "APK");
  const report = command(tools.aapt2, ["dump", "badging", file]);
  const identity = /^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'/m.exec(report);
  if (!identity || identity[1] !== QA_PACKAGE || !/^application-debuggable\s*$/m.test(report)) {
    throw new Error(`Expected a debuggable ${QA_PACKAGE} APK`);
  }
  const minSdk = Number(/^sdkVersion:'(\d+)'/m.exec(report)?.[1]);
  const targetSdk = Number(/^targetSdkVersion:'(\d+)'/m.exec(report)?.[1]);
  const launcher = /^launchable-activity: name='([^']+)'/m.exec(report)?.[1];
  if (minSdk !== 31 || !Number.isInteger(targetSdk) || targetSdk < 34 || launcher !== QA_LAUNCHER) {
    throw new Error("APK has an unexpected API floor, target API or launcher component");
  }
  const signed = command(tools.java, ["-jar", tools.apksigner, "verify", "--print-certs", file]);
  const digests = [...signed.matchAll(/^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$/gm)];
  if (digests.length !== 1) throw new Error("Expected exactly one verified APK signer");
  return { file, versionCode: Number(identity[2]), versionName: identity[3], minSdk, targetSdk,
    signer: digests[0][1].toLowerCase() };
}

function assertProjectionIdle(shell) {
  const projection = shell(["dumpsys", "media_projection"]);
  if (!/\bMedia Projection:\s*(?:null|none)\s*(?:\r?\n|$)/i.test(projection)) {
    throw new Blocked("Android reports an active screen-sharing session or an unreadable projection state");
  }
}

function resumedActivity(shell) {
  const report = shell(["dumpsys", "activity", "activities"]);
  const top = /\btopResumedActivity\s*[:=]\s*ActivityRecord\{[^\r\n]*?\bu0\s+([\w.]+\/[$.\w]+)/m.exec(report);
  const resumed = /\bmResumedActivity\s*[:=]\s*ActivityRecord\{[^\r\n]*?\bu0\s+([\w.]+\/[$.\w]+)/m.exec(report);
  return top?.[1] || resumed?.[1] || null;
}

function qualifiedComponent(component) {
  const [pkg, activity] = component.trim().split("/");
  return `${pkg}/${activity.startsWith(".") ? pkg + activity : activity}`;
}

function assertPhysicalIdle(shell) {
  const home = shell(["cmd", "package", "resolve-activity", "--brief", "--user", "0",
    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME"])
    .split(/\r?\n/).find(line => /^[\w.]+\/[$.\w]+\s*$/.test(line));
  const resumed = resumedActivity(shell);
  if (!home || !resumed || (qualifiedComponent(resumed) !== qualifiedComponent(home)
      && resumed.split("/")[0] !== QA_PACKAGE)) {
    throw new Blocked("Leave the physical device unlocked at its launcher before starting the isolated test");
  }
  const windows = shell(["dumpsys", "window", "windows"]);
  if (!/WINDOW MANAGER WINDOWS/i.test(windows) || !/\bWindow #\d+/.test(windows)) {
    throw new Blocked("Could not verify the physical device window state");
  }
  const activeOverlay = windows.split(/(?=\bWindow #\d+)/).some(window =>
    /\bty=APPLICATION_OVERLAY\b/.test(window) && /mHasSurface=true/.test(window)
      && /mViewVisibility=0x0\b/.test(window));
  if (activeOverlay) throw new Blocked("A floating window is already visible on the physical device");
}

function inspectDevice(shell, serial, requestedApi) {
  const api = Number(shell(["getprop", "ro.build.version.sdk"]).trim());
  if (!API_LEVELS.includes(api) || (requestedApi && api !== requestedApi)) {
    throw new Blocked(`Unexpected Android API ${api}`);
  }
  if (shell(["getprop", "sys.boot_completed"]).trim() !== "1" || shell(["am", "get-current-user"]).trim() !== "0") {
    throw new Blocked("The Android owner profile has not finished booting");
  }
  const emulator = /^emulator-\d+$/.test(serial)
    && ["ro.kernel.qemu", "ro.boot.qemu"].some(property => shell(["getprop", property]).trim() === "1");
  return { apiLevel: api, deviceType: emulator ? "emulator" : "physical" };
}

function installedVersion(shell) {
  const output = shell(["dumpsys", "package", QA_PACKAGE]);
  const version = /\bversionCode=(\d+)\b/.exec(output);
  if (!version) throw new Error("Could not determine the installed QA version");
  return Number(version[1]);
}

async function checkLaunch(shell, adb, uiPath, pause) {
  const started = shell(["am", "start", "-W", "--user", "0", "-a", "android.intent.action.MAIN",
    "-c", "android.intent.category.LAUNCHER", "-n", `${QA_PACKAGE}/${QA_LAUNCHER}`]);
  if (!/^Status: ok\s*$/m.test(started)) throw new Error("Android failed to start the QA launcher");
  if (!await waitUntil(() => resumedActivity(shell) === `${QA_PACKAGE}/${QA_ACTIVITY}`, 20, pause)) {
    throw new Error("QA settings activity never reached the foreground");
  }
  try {
    const ready = await waitUntil(() => {
      if (resumedActivity(shell) !== `${QA_PACKAGE}/${QA_ACTIVITY}`) return false;
      try {
        const dump = shell(["uiautomator", "dump", uiPath], { timeout: 15000 });
        if (!dump.includes(uiPath)) return false;
        const xml = adb(["exec-out", "cat", uiPath]);
        const ownNodes = (xml.match(/<node\s+[^>]*>/g) || [])
          .filter(node => node.includes(`package="${QA_PACKAGE}"`));
        return ownNodes.some(node => /class="android\.webkit\.WebView"/.test(node))
          && ownNodes.some(node => /(?:text|content-desc)="(?:打开侧栏|Open sidebar|选择模型|Choose model)"/.test(node));
      } catch {
        return false;
      }
    }, 4, pause);
    if (!ready) throw new Error("Native UI dump did not expose the SERANS-ATE WebView and a home control");
  } finally {
    shell(["rm", "-f", uiPath]);
  }
}

async function waitUntil(check, attempts, pause) {
  for (let count = 0; count < attempts; count++) {
    if (check()) return true;
    if (count < attempts - 1) await pause(600);
  }
  return false;
}

async function smoke(argv, dependencies = {}) {
  const options = parseOptions(argv);
  const evidence = { status: "failed", mode: options["preflight-only"] ? "preflight" : "smoke", checks: [] };
  const command = dependencies.command || invoke;
  const pause = dependencies.pause || delay;
  try {
    const requestedApi = options.api ? Number(options.api) : null;
    if (options.api && !API_LEVELS.includes(requestedApi)) throw new Error("Use API 31, 33, 34 or 35");
    if (options["preflight-only"] && (options.apk || options["upgrade-apk"] || options["rollback-apk"])) {
      throw new Error("Do not supply APKs in read-only preflight mode");
    }
    if (options["rollback-apk"] && !options["upgrade-apk"]) {
      throw new Error("--rollback-apk also requires --upgrade-apk");
    }
    const tools = (dependencies.toolPaths || toolPaths)(options);
    const base = options["preflight-only"] ? null : inspectApk(options.apk, tools, command);
    const upgrade = options["upgrade-apk"] ? inspectApk(options["upgrade-apk"], tools, command) : null;
    const rollback = options["rollback-apk"] ? inspectApk(options["rollback-apk"], tools, command) : null;
    if (upgrade && (upgrade.signer !== base.signer || upgrade.versionCode <= base.versionCode)) {
      throw new Error("Upgrade must use the same verified signer and a higher versionCode");
    }
    if (rollback && (rollback.signer !== upgrade.signer || rollback.versionCode <= upgrade.versionCode)) {
      throw new Error("Forward rollback must use the same verified signer and a versionCode higher than the upgrade");
    }
    const serial = selectDevice(options, tools, command);
    const adb = (args, config) => command(tools.adb, ["-s", serial, ...args], config);
    const shell = (args, config) => adb(["shell", "-T", ...args], config);
    Object.assign(evidence, inspectDevice(shell, serial, requestedApi));
    if (evidence.deviceType === "physical" && !options.serial) {
      throw new Blocked("Pass --serial explicitly for a physical device");
    }
    const checkIdle = () => {
      assertProjectionIdle(shell);
      if (evidence.deviceType === "physical") assertPhysicalIdle(shell);
    };
    checkIdle();
    evidence.checks.push("Android owner profile is ready and no screen-sharing session is active");
    if (options["preflight-only"]) {
      evidence.status = "passed";
      return evidence;
    }
    if (shell(["pm", "list", "packages", "--user", "0", QA_PACKAGE]).split(/\r?\n/)
      .some(line => line.trim() === `package:${QA_PACKAGE}`)
      || /Package \[local\.seransate\.ci\]/.test(shell(["dumpsys", "package", QA_PACKAGE]))) {
      throw new Blocked("An existing isolated QA installation is present. This test never clears or replaces it");
    }
    const uiPath = `/data/local/tmp/serans-ci-${randomUUID()}.xml`;
    evidence.packageName = QA_PACKAGE;
    evidence.baseVersionCode = base.versionCode;
    evidence.baseVersionName = base.versionName;
    checkIdle();
    if (!/^Success\s*$/m.test(adb(["install", "--user", "0", base.file], { timeout: 90000 }))) {
      throw new Error("Fresh isolated APK install was unsuccessful");
    }
    if (installedVersion(shell) !== base.versionCode) throw new Error("Fresh install version did not match the APK");
    checkIdle();
    await checkLaunch(shell, adb, uiPath, pause);
    evidence.checks.push("Fresh isolated install, launcher cold start and accessible WebView home");
    if (upgrade) {
      const markerPath = "files/compat-smoke.marker";
      const marker = randomUUID();
      const markerMatches = () => shell(["run-as", QA_PACKAGE, "cat", markerPath]).trim() === marker;
      shell(["run-as", QA_PACKAGE, "mkdir", "-p", "files"]);
      shell(["run-as", QA_PACKAGE, "tee", markerPath], { input: marker + "\n" });
      if (!markerMatches()) throw new Error("Could not create the upgrade data marker");
      const installReplacement = async (apk, operation) => {
        checkIdle();
        if (!/^Success\s*$/m.test(adb(["install", "-r", "--user", "0", apk.file], { timeout: 90000 }))) {
          throw new Error(`${operation} install was unsuccessful`);
        }
        if (installedVersion(shell) !== apk.versionCode) {
          throw new Error(`${operation} installed version did not match the APK`);
        }
        if (!markerMatches()) throw new Error(`${operation} did not preserve app data`);
        checkIdle();
        shell(["am", "force-stop", "--user", "0", QA_PACKAGE]);
        await checkLaunch(shell, adb, uiPath, pause);
        if (!markerMatches()) throw new Error(`${operation} did not preserve app data after restart`);
      };
      await installReplacement(upgrade, "In-place upgrade");
      evidence.upgradeVersionCode = upgrade.versionCode;
      evidence.upgradeVersionName = upgrade.versionName;
      evidence.checks.push("Same-signer in-place upgrade retained pre-existing app-private data and restarted");
      if (rollback) {
        await installReplacement(rollback, "Forward rollback");
        evidence.rollbackVersionCode = rollback.versionCode;
        evidence.rollbackVersionName = rollback.versionName;
        evidence.checks.push("Higher-version-code rollback retained the original app-private data and restarted");
      }
    }
    evidence.status = "passed";
  } catch (error) {
    evidence.status = error instanceof Blocked ? "blocked" : "failed";
    evidence.reason = error.message;
  } finally {
    if (options.evidence) {
      fs.mkdirSync(path.dirname(path.resolve(options.evidence)), { recursive: true });
      fs.writeFileSync(options.evidence, JSON.stringify(evidence, null, 2) + "\n");
    }
  }
  return evidence;
}

if (require.main === module) {
  smoke(process.argv.slice(2)).then(evidence => {
    console.log(JSON.stringify(evidence, null, 2));
    process.exitCode = evidence.status === "passed" ? 0 : evidence.status === "blocked" ? 2 : 1;
  }).catch(error => {
    console.error(error.message);
    process.exitCode = 1;
  });
}

module.exports = { smoke };
