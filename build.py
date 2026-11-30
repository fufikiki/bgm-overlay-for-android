"""不用 Gradle 的 Android 打包脚本：aapt2 -> javac -> d8 -> zipalign -> apksigner。

用法：
    python build.py            # 完整构建，产物在 out/BGMOverlay-1.5.1.apk
    python build.py --clean    # 先清 build/
"""
import glob
import os
import shutil
import subprocess
import sys
import zipfile

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    sys.stderr.reconfigure(encoding="utf-8", errors="replace")


def decode_output(raw):
    for enc in ("utf-8", "mbcs", "gbk"):
        try:
            return raw.decode(enc)
        except (UnicodeDecodeError, LookupError):
            continue
    return raw.decode("utf-8", "replace")


ROOT = os.path.dirname(os.path.abspath(__file__))
SDK = os.path.normpath(os.path.join(ROOT, "..", "_tools", "Android", "Sdk"))
BUILD_TOOLS = os.path.join(SDK, "build-tools", "36.0.0")
ANDROID_JAR = os.path.join(SDK, "platforms", "android-34", "android.jar")
BUILD = os.path.join(ROOT, "build")
OUT = os.path.join(ROOT, "out")
KEYSTORE = os.path.join(ROOT, "keystore.jks")
KEY_ALIAS = "bgmkey"
KEY_PASS = os.environ.get("BGM_KEY_PASS", "bgm12345")
APK_NAME = "BGMOverlay-1.5.1.apk"

AAPT2 = os.path.join(BUILD_TOOLS, "aapt2.exe")
D8 = os.path.join(BUILD_TOOLS, "d8.bat")
ZIPALIGN = os.path.join(BUILD_TOOLS, "zipalign.exe")
APKSIGNER = os.path.join(BUILD_TOOLS, "apksigner.bat")


def find_jdk():
    """找带 jar.exe 的 JDK，返回 (java_home, bin)。"""
    candidates = []
    v = os.environ.get("JAVA_HOME")
    if v:
        candidates.append(v)
    candidates += glob.glob(r"C:\Program Files\Java\*")
    candidates += glob.glob(r"C:\Program Files\Eclipse Adoptium\*")
    candidates += glob.glob(r"E:\WorkTool\Java\*")
    javac = shutil.which("javac")
    if javac:
        candidates.append(os.path.dirname(os.path.dirname(javac)))
    for c in candidates:
        if c and os.path.exists(os.path.join(c, "bin", "jar.exe")):
            return c, os.path.join(c, "bin")
    return None, None


JAVA_HOME, JDK_BIN = find_jdk()
if JDK_BIN:
    os.environ["JAVA_HOME"] = JAVA_HOME
    os.environ["PATH"] = JDK_BIN + os.pathsep + os.environ.get("PATH", "")
    print("JDK: %s" % JAVA_HOME)
else:
    print("!! 没找到带 jar.exe 的 JDK")


def run(cmd, allow_fail=False):
    printable = " ".join(cmd) if isinstance(cmd, list) else cmd
    print(">> " + printable)
    p = subprocess.run(cmd, cwd=ROOT, capture_output=True)
    out = decode_output((p.stdout or b"") + (p.stderr or b""))
    if out.strip():
        print(out.rstrip())
    if p.returncode != 0 and not allow_fail:
        print("!! command failed with exit %d" % p.returncode)
        sys.exit(p.returncode)
    return p.returncode


def need(path, label):
    if not os.path.exists(path):
        print("!! missing %s: %s" % (label, path))
        sys.exit(2)


def main():
    if not os.path.isdir(BUILD_TOOLS):
        print("!! Android SDK build-tools 不在 %s" % BUILD_TOOLS)
        sys.exit(2)
    need(ANDROID_JAR, "android.jar")
    need(AAPT2, "aapt2")
    need(D8, "d8")

    if "--clean" in sys.argv and os.path.isdir(BUILD):
        shutil.rmtree(BUILD)

    for d in ["gen", "classes", "dex"]:
        os.makedirs(os.path.join(BUILD, d), exist_ok=True)
    os.makedirs(OUT, exist_ok=True)

    res_zip = os.path.join(BUILD, "res.zip")
    unsigned = os.path.join(BUILD, "app-unsigned.apk")
    aligned = os.path.join(BUILD, "app-aligned.apk")
    classes_dir = os.path.join(BUILD, "classes")
    dex_dir = os.path.join(BUILD, "dex")

    print("\n=== 1/7 编译资源 ===")
    run([AAPT2, "compile", "--dir", os.path.join(ROOT, "res"), "-o", res_zip])

    print("\n=== 2/7 链接资源 + 生成 R.java ===")
    run([AAPT2, "link",
         "-I", ANDROID_JAR,
         "--manifest", os.path.join(ROOT, "AndroidManifest.xml"),
         "-o", unsigned,
         "--java", os.path.join(BUILD, "gen"),
         "--min-sdk-version", "24",
         "--target-sdk-version", "34",
         "--auto-add-overlay",
         res_zip])

    print("\n=== 3/7 javac ===")
    sources = glob.glob(os.path.join(ROOT, "java", "**", "*.java"), recursive=True)
    sources += glob.glob(os.path.join(BUILD, "gen", "**", "*.java"), recursive=True)
    print("   %d java 文件" % len(sources))
    run(["javac", "-encoding", "UTF-8", "--release", "8",
         "-Xlint:-options", "-nowarn",
         "-classpath", ANDROID_JAR,
         "-d", classes_dir] + sources)

    print("\n=== 4/7 d8 -> dex ===")
    classes_jar = os.path.join(BUILD, "classes.jar")
    run(["jar", "cf", classes_jar, "-C", classes_dir, "."])
    run([D8, "--release", "--min-api", "24", "--lib", ANDROID_JAR,
         "--output", dex_dir, classes_jar])
    dex_path = os.path.join(dex_dir, "classes.dex")
    need(dex_path, "classes.dex")

    print("\n=== 5/7 把 dex 塞进 apk ===")
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as z:
        names = z.namelist()
        if "classes.dex" in names:
            print("!! apk 里已经有一个 classes.dex")
            sys.exit(3)
        z.write(dex_path, "classes.dex")
    print("   ok")

    print("\n=== 6/7 zipalign ===")
    run([ZIPALIGN, "-f", "-p", "4", unsigned, aligned])

    print("\n=== 7/7 apksigner ===")
    if not os.path.exists(KEYSTORE):
        print("   生成签名用的 keystore")
        run(["keytool", "-genkeypair", "-v", "-keystore", KEYSTORE,
             "-storetype", "PKCS12", "-alias", KEY_ALIAS,
             "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
             "-storepass", KEY_PASS, "-keypass", KEY_PASS,
             "-dname", "CN=BGM Overlay, OU=Fish, O=Fish, L=Guangzhou, ST=Guangdong, C=CN"])
    final_apk = os.path.join(OUT, APK_NAME)
    if os.path.exists(final_apk):
        os.remove(final_apk)
    run([APKSIGNER, "sign",
         "--ks", KEYSTORE,
         "--ks-key-alias", KEY_ALIAS,
         "--ks-pass", "pass:" + KEY_PASS,
         "--key-pass", "pass:" + KEY_PASS,
         "--v1-signing-enabled", "true",
         "--v2-signing-enabled", "true",
         "--out", final_apk,
         aligned])

    run([APKSIGNER, "verify", "--verbose", "--print-certs", final_apk])
    run([AAPT2, "dump", "badging", final_apk])

    size = os.path.getsize(final_apk)
    print("\n=== DONE ===")
    print("APK : %s" % final_apk)
    print("size: %.2f MB (%d bytes)" % (size / 1048576.0, size))


if __name__ == "__main__":
    main()
