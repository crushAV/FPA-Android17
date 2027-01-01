#!/usr/bin/env python3
"""构建冒烟矩阵的 4 个最小样例 APK（Android 12+/targetSdk 37，arm64-v8a）。

依赖 ANDROID_HOME（aapt2/javac/d8/zipalign/apksigner）与 NDK（构建 native 样例）。
输出：build/smoke/samples/{no_check,java_check,native_check,large_apk}.apk
"""
from __future__ import annotations

import os
import secrets
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "build" / "smoke" / "samples"
WORK = ROOT / "build" / "smoke" / "samples_work"
SDK = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/home/user/android-sdk")
JAVA_HOME = os.environ.get("JAVA_HOME", "")
BUILD_TOOLS = sorted((SDK / "build-tools").glob("*"))[-1] if (SDK / "build-tools").exists() else None
ANDROID_JAR = sorted((SDK / "platforms").glob("android-*/android.jar"))[-1] if (SDK / "platforms").exists() else None
NDK = sorted((SDK / "ndk").glob("*"))[-1] if (SDK / "ndk").exists() else None


def run(cmd: list[str], cwd: Path | None = None) -> None:
    print("[build-samples]", " ".join(str(c) for c in cmd[:4]), "...")
    subprocess.run([str(c) for c in cmd], cwd=cwd, check=True)


def tool(name: str) -> Path:
    if BUILD_TOOLS is None:
        raise SystemExit("ANDROID_HOME/build-tools not found")
    p = BUILD_TOOLS / name
    if not p.exists():
        raise SystemExit(f"missing build tool {p}")
    return p


def java_exe(name: str) -> str:
    if JAVA_HOME and (Path(JAVA_HOME) / "bin" / name).exists():
        return str(Path(JAVA_HOME) / "bin" / name)
    return name


def ensure_keystore(path: Path) -> None:
    if path.exists():
        return
    run([java_exe("keytool"), "-genkeypair", "-keystore", str(path), "-storepass", "android",
         "-keypass", "android", "-alias", "debug", "-keyalg", "RSA", "-keysize", "2048",
         "-validity", "10000", "-dname", "CN=FPA Smoke, O=Smoke"])


def build_apk(case_id: str, package: str, activity_source: str, extra_native: Path | None = None,
              large_asset: bool = False) -> None:
    case_dir = WORK / case_id
    if case_dir.exists():
        shutil.rmtree(case_dir)
    (case_dir / "src" / "fun" / "fpa" / "smoke" / case_id.replace("_", "")).mkdir(parents=True)
    (case_dir / "gen").mkdir()
    manifest = case_dir / "AndroidManifest.xml"
    pkg_dir = case_id.replace("_", "")
    manifest.write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    package="{package}" android:versionCode="1" android:versionName="1.0">
    <uses-sdk android:minSdkVersion="32" android:targetSdkVersion="37" />
    <application android:label="{case_id}" android:allowBackup="false">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
''', encoding="utf-8")
    src = case_dir / "src" / "fun" / "fpa" / "smoke" / pkg_dir / "MainActivity.java"
    src.write_text(activity_source, encoding="utf-8")
    base = case_dir / "base.apk"
    run([tool("aapt2"), "link", "--manifest", manifest, "-I", ANDROID_JAR, "-o", base,
         "--java", case_dir / "gen", "--min-sdk-version", "32", "--target-sdk-version", "37"])
    classes = case_dir / "classes"
    classes.mkdir()
    sources = [src] + list((case_dir / "gen").rglob("*.java"))
    run([java_exe("javac"), "-source", "17", "-target", "17", "-classpath", ANDROID_JAR,
         "-d", classes] + sources)
    dex_dir = case_dir / "dex"
    dex_dir.mkdir()
    d8_jar = BUILD_TOOLS / "lib" / "d8.jar"
    if d8_jar.exists():
        d8_cmd = [java_exe("java"), "-cp", d8_jar, "com.android.tools.r8.D8"]
    else:
        d8_cmd = [tool("d8")]
    run(d8_cmd + ["--release", "--min-api", "32", "--lib", ANDROID_JAR, "--output", dex_dir]
        + list(classes.rglob("*.class")))
    with zipfile.ZipFile(base, "a", zipfile.ZIP_DEFLATED) as zf:
        zf.write(dex_dir / "classes.dex", "classes.dex")
        if extra_native is not None:
            zf.write(extra_native, "lib/arm64-v8a/" + extra_native.name)
        if large_asset:
            # 60MB 不可压缩数据，模拟大体积目标 APK
            zf.writestr("assets/pad.bin", secrets.token_bytes(60 * 1024 * 1024),
                        compress_type=zipfile.ZIP_STORED)
    unsigned = case_dir / "aligned.apk"
    run([tool("zipalign"), "-f", "-P", "16", "4", base, unsigned])
    ks = WORK / "debug.jks"
    ensure_keystore(ks)
    OUT.mkdir(parents=True, exist_ok=True)
    out_apk = OUT / f"{case_id}.apk"
    run([java_exe("java"), "-jar", BUILD_TOOLS / "lib" / "apksigner.jar", "sign", "--ks", ks,
         "--ks-pass", "pass:android", "--key-pass", "pass:android", "--out", out_apk, unsigned])
    print("[build-samples] built", out_apk)


NO_CHECK = '''package fun.fpa.smoke.nocheck;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Log.i("FPASmoke", "no_check started");
    }
}
'''

JAVA_CHECK = '''package fun.fpa.smoke.javacheck;
import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.util.Log;
import java.security.MessageDigest;
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_SIGNATURES);
            if (pi.signatures != null && pi.signatures.length > 0) {
                byte[] d = MessageDigest.getInstance("SHA-256").digest(pi.signatures[0].toByteArray());
                StringBuilder sb = new StringBuilder();
                for (byte x : d) sb.append(String.format("%02x", x));
                Log.i("FPASmoke", "java signature sha256=" + sb);
            }
        } catch (Throwable t) {
            Log.e("FPASmoke", "signature check failed", t);
        }
    }
}
'''

NATIVE_CHECK = '''package fun.fpa.smoke.nativecheck;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
public class MainActivity extends Activity {
    static { System.loadLibrary("smokecheck"); }
    private native long nativeOpenApk(String path);
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String path = getApplicationInfo().sourceDir;
        long size = nativeOpenApk(path);
        Log.i("FPASmoke", "native open apk size=" + size + " path=" + path);
    }
}
'''

NATIVE_C = r'''
#include <jni.h>
#include <stdio.h>
JNIEXPORT jlong JNICALL
Java_fun_fpa_smoke_nativecheck_MainActivity_nativeOpenApk(JNIEnv *env, jobject thiz, jstring path) {
    const char *p = (*env)->GetStringUTFChars(env, path, 0);
    FILE *f = fopen(p, "rb");
    long size = -1;
    if (f) {
        fseek(f, 0, SEEK_END);
        size = ftell(f);
        fclose(f);
    }
    (*env)->ReleaseStringUTFChars(env, path, p);
    return size;
}
'''

LARGE = '''package fun.fpa.smoke.large;
import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Log.i("FPASmoke", "large apk started");
    }
}
'''


def main() -> int:
    if ANDROID_JAR is None or BUILD_TOOLS is None:
        raise SystemExit("ANDROID_HOME 未配置或缺少 platforms/build-tools")
    build_apk("no_check", "fun.fpa.smoke.nocheck", NO_CHECK)
    build_apk("java_check", "fun.fpa.smoke.javacheck", JAVA_CHECK)
    native_so = None
    if NDK is not None:
        cpp_dir = WORK / "native_build"
        cpp_dir.mkdir(parents=True, exist_ok=True)
        cpp_file = cpp_dir / "smokecheck.c"
        cpp_file.write_text(NATIVE_C, encoding="utf-8")
        native_so = cpp_dir / "libsmokecheck.so"
        clang = NDK / "toolchains" / "llvm" / "prebuilt" / "linux-x86_64" / "bin" / "aarch64-linux-android32-clang"
        run([clang, "-shared", "-fPIC", "-O2", "-o", native_so, cpp_file])
    else:
        print("[build-samples] NDK 不存在，跳过 native_check 的 .so（将只有空壳，需安装 NDK 后重跑）", file=sys.stderr)
    build_apk("native_check", "fun.fpa.smoke.nativecheck", NATIVE_CHECK, extra_native=native_so)
    build_apk("large_apk", "fun.fpa.smoke.large", LARGE, large_asset=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
