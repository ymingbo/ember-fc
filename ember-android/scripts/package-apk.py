#!/usr/bin/env python3
# ------------------------------------------------------------------------
# 名称：package-apk.py
# 说明：把安卓 debug 构建产物按统一命名规范复制到输出目录。
# 用法：python3 scripts/package-apk.py [输出目录]
#
#   默认输出到项目根的 dist-packages/ 目录。
#
#   🔴 命名规范（2026-12-22 先生明确统一，工作区发送用）：
#     正式包  EmberFC-android-v{版本号}.apk
#             例：EmberFC-android-v1.5.1.apk
#     测试包  EmberFC-android-v{版本号}-test-v{versionCode}.apk
#             例：EmberFC-android-v1.5.1-test-v131.apk
#             版本号取 app/build.gradle 的 versionName，v 号取 versionCode。
#
#     **这套命名只用于工作区打包发给先生**；发布到仓库的格式不变，
#     仍走 publish_submit.py 的既有发布标准。
#
#   versionCode 单独取，是为了让安卓包能「覆盖安装」——安卓要求
#   versionCode 递增，否则装不上。文件名里带上它方便对号入座。
# ------------------------------------------------------------------------

import hashlib
import re
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent          # ember-android/
GRADLE = ROOT / "app" / "build.gradle"
APK = ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"


def read_gradle_versions() -> tuple[str, int]:
    """从 app/build.gradle 里读 versionName 与 versionCode。"""
    text = GRADLE.read_text(encoding="utf-8")
    name_m = re.search(r"versionName\s+'([^']+)'", text)
    code_m = re.search(r"versionCode\s+(\d+)", text)
    if not name_m or not code_m:
        sys.exit("错误：无法从 app/build.gradle 解析 versionName / versionCode。")
    return name_m.group(1), int(code_m.group(1))


def read_build_release() -> str | None:
    """读生成的 BuildConfig.java 里的 BUILD_RELEASE 值（正式发布标志）。
    None 表示找不到（老构建产物没有该字段）。"""
    bc = ROOT / "app" / "build" / "generated" / "source" / "buildConfig" / "debug" / "com" / "ymingbo" / "ember" / "BuildConfig.java"
    if not bc.is_file():
        return None
    m = re.search(r'BUILD_RELEASE\s*=\s*"([^"]*)"', bc.read_text(encoding="utf-8"))
    return m.group(1) if m else None


def main() -> None:
    if not APK.is_file():
        sys.exit(
            f"错误：{APK} 不存在。\n"
            "请先构建：cd ember-android && ./gradlew assembleDebug"
        )

    version_name, version_code = read_gradle_versions()

    # 开发/测试包带上 v 号；正式包不带（先生 2026-12-22 定的规范）。
    is_release = "--release" in sys.argv
    # 防呆（2026-12-23）：正式包必须是 EMBER_RELEASE=1 构建的，
    # 否则关于框里显示的版本号还带 -test-v 后缀（先生已反馈过一次）。
    build_release = read_build_release()
    if is_release and build_release != "1":
        sys.exit(
            "错误：当前 APK 不是正式构建（BuildConfig.BUILD_RELEASE=%r），关于框会带测试后缀。\n"
            "请用正式标志重建：EMBER_RELEASE=1 ./gradlew assembleDebug && "
            "python3 scripts/package-apk.py --release" % (build_release,)
        )
    if is_release:
        out_name = f"EmberFC-android-v{version_name}.apk"
        label = "正式发布版"
    else:
        out_name = f"EmberFC-android-v{version_name}-test-v{version_code}.apk"
        label = "开发测试版"

    out_dir = ROOT.parent / "dist-packages"
    for arg in sys.argv[1:]:
        if not arg.startswith("--"):
            out_dir = Path(arg)
    out_dir.mkdir(parents=True, exist_ok=True)

    out = out_dir / out_name
    if out.exists():
        out.unlink()
    shutil.copy2(APK, out)

    size = out.stat().st_size
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    print(f"版本：v{version_name}（{label}，versionCode {version_code}）")
    print(f"输出：{out}")
    print(f"大小：{size} 字节（{size / 1024 / 1024:.2f} MB）")
    print(f"SHA-256：{digest}")


if __name__ == "__main__":
    main()
