"""CI build of the XenonLM app (GitHub Actions). Same Gradle project as app/cloud/build/run.py (which runs on Kaggle).
usage: python3 app/ci_build.py <versionCode> <versionName> <out.apk>   -> UNSIGNED release APK (signing happens in the workflow)"""
import glob, os, shutil, subprocess, sys
CODE, NAME, OUT = sys.argv[1], sys.argv[2], os.path.abspath(sys.argv[3])
IN = os.path.join(os.path.dirname(os.path.abspath(__file__)), "app")                     # app/app: src/, res/, AndroidManifest.xml
P = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "xenon-proj"); SDK = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "/usr/local/lib/android/sdk"
def sh(c, cwd=None, check=True, tail=40):
    print("$", c[:200], flush=True); r = subprocess.run(c, shell=True, cwd=cwd, capture_output=True, text=True, executable="/bin/bash"); out = (r.stdout + r.stderr).strip().splitlines()
    print("\n".join(out[-tail:]), flush=True); print("-> exit", r.returncode, flush=True)
    if check and r.returncode: sys.exit(r.returncode)
    return r
shutil.rmtree(P, ignore_errors=True); os.makedirs(f"{P}/app")
for d in ("src", "res"): shutil.copytree(f"{IN}/{d}", f"{P}/app/{d}")
m = open(f"{IN}/AndroidManifest.xml").read().replace('package="com.xenonlm.app"', ""); open(f"{P}/app/AndroidManifest.xml", "w").write(m)
open(f"{P}/local.properties", "w").write(f"sdk.dir={SDK}\n")
open(f"{P}/settings.gradle.kts", "w").write('pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositories { google(); mavenCentral() } }\nrootProject.name = "xenon"\ninclude(":app")\n')
open(f"{P}/build.gradle.kts", "w").write('plugins {\n  id("com.android.application") version "8.5.2" apply false\n  id("org.jetbrains.kotlin.android") version "2.0.21" apply false\n}\n')
open(f"{P}/gradle.properties", "w").write("org.gradle.jvmargs=-Xmx6g\nandroid.useAndroidX=true\nkotlin.daemon.jvmargs=-Xmx4g\n")
open(f"{P}/app/build.gradle.kts", "w").write(f'''plugins {{ id("com.android.application"); id("org.jetbrains.kotlin.android") }}
android {{
  namespace = "com.xenonlm.app"; compileSdk = 34
  defaultConfig {{ applicationId = "com.xenonlm.app"; minSdk = 26; targetSdk = 34; versionCode = {int(CODE)}; versionName = "{NAME}"; ndk {{ abiFilters += "arm64-v8a" }} }}
  buildTypes {{ release {{ isMinifyEnabled = false }} }}
  sourceSets["main"].java.srcDirs("src"); sourceSets["main"].res.srcDirs("res"); sourceSets["main"].manifest.srcFile("AndroidManifest.xml")
  compileOptions {{ sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }}
  kotlinOptions {{ jvmTarget = "17" }}
  lint {{ checkReleaseBuilds = false; abortOnError = false }}
  packaging {{ jniLibs {{ useLegacyPackaging = true }} }}
}}
dependencies {{
  implementation("com.google.mlkit:translate:17.0.3")
  implementation("com.google.mlkit:language-id:17.0.6")
  implementation("com.alphacephei:vosk-android:0.3.47")
  implementation("net.java.dev.jna:jna:5.13.0@aar")
}}
''')
r = sh(f"gradle --no-daemon --console=plain assembleRelease 2>&1 | tail -n 60", cwd=P, check=False, tail=60)
apk = glob.glob(f"{P}/app/build/outputs/apk/release/*.apk")
if not apk: sys.exit("no APK produced")
shutil.copy(apk[0], OUT); print("APK", os.path.getsize(OUT), "bytes ->", OUT, flush=True)
