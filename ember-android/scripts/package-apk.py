#!/usr/bin/env python3
# ------------------------------------------------------------------------
# 名称：package-apk.py
# 说明：把安卓 release 变体构建产物按统一命名规范复制到输出目录。
# 用法：python3 scripts/package-apk.py [输出目录] [--release|--debug]
#   默认（无 --release）：release 变体 + 测试版号（须 EMBER_TEST=1 构建）
#   --release：正式包（release 变体，BUILD_RELEASE=1）
#   --debug：退路，用 debug 变体的 APK（排查混淆问题时用）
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
APK_DEBUG = ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
APK_RELEASE = ROOT / "app" / "build" / "outputs" / "apk" / "release" / "app-release.apk"
# 默认用 debug（本地测试包）；--release 时用 release 变体（P1-8）。


def read_gradle_versions() -> tuple[str, int]:
    """从 app/build.gradle 里读 versionName 与 versionCode。"""
    text = GRADLE.read_text(encoding="utf-8")
    name_m = re.search(r"versionName\s+'([^']+)'", text)
    code_m = re.search(r"versionCode\s+(\d+)", text)
    if not name_m or not code_m:
        sys.exit("错误：无法从 app/build.gradle 解析 versionName / versionCode。")
    return name_m.group(1), int(code_m.group(1))


def read_build_release(variant: str = "debug") -> str | None:
    """读生成的 BuildConfig.java 里的 BUILD_RELEASE 值（正式发布标志）。
    None 表示找不到（老构建产物没有该字段）。"""
    bc = (ROOT / "app" / "build" / "generated" / "source" / "buildConfig"
          / variant / "com" / "ymingbo" / "ember" / "BuildConfig.java")
    if not bc.is_file():
        return None
    m = re.search(r'BUILD_RELEASE\s*=\s*"([^"]*)"', bc.read_text(encoding="utf-8"))
    return m.group(1) if m else None


def read_build_type() -> str | None:
    """读 BuildConfig.java 里的 BUILD_TYPE（debug/release）。"""
    bc = (ROOT / "app" / "build" / "generated" / "source" / "buildConfig"
          / "release" / "com" / "ymingbo" / "ember" / "BuildConfig.java")
    if not bc.is_file():
        return None
    m = re.search(r'BUILD_TYPE\s*=\s*"([^"]*)"', bc.read_text(encoding="utf-8"))
    return m.group(1) if m else None


def main() -> None:
    # P1-8（2026-12-24 先生拍板：改用 release 变体 + 接受混淆）：
    # 从此 APK 一律来自 release 变体（有签名配置、走 R8 混淆）。
    #   --release  → 正式包（BUILD_RELEASE=1，不带 -test 后缀）
    #   无参数     → 测试包（BUILD_RELEASE=0，带 -test-vN 后缀）；
    #                构建时用 `EMBER_TEST=1 ./gradlew assembleRelease`
    # --debug 仅作为退路保留（真机排查混淆问题时用）。
    is_release = "--release" in sys.argv
    use_debug_variant = "--debug" in sys.argv
    variant = "debug" if use_debug_variant else "release"
    apk = APK_DEBUG if use_debug_variant else APK_RELEASE
    if not apk.is_file():
        sys.exit(
            f"错误：{apk} 不存在。\n"
            f"请先构建：cd ember-android && ./gradlew "
            f"{'assembleDebug' if use_debug_variant else 'assembleRelease'}"
        )

    version_name, version_code = read_gradle_versions()

    # 开发/测试包带上 v 号；正式包不带（先生 2026-12-22 定的规范）。
    # 防呆：正式包必须是 BUILD_RELEASE="1" 构建的（否则关于框显示测试版号）；
    # 测试包（release 变体）必须是 BUILD_RELEASE="0"（EMBER_TEST=1 构建）。
    build_release = read_build_release(variant)
    if is_release and build_release != "1":
        sys.exit(
            "错误：当前 APK 不是正式构建（BuildConfig.BUILD_RELEASE=%r），关于框会带测试后缀。\n"
            "请用正式标志重建：./gradlew assembleRelease && "
            "python3 scripts/package-apk.py --release" % (build_release,)
        )
    if not is_release and not use_debug_variant and build_release != "0":
        sys.exit(
            "错误：当前 APK 是正式构建（BuildConfig.BUILD_RELEASE=%r），测试包需带测试版号。\n"
            "请用测试标志重建：EMBER_TEST=1 ./gradlew assembleRelease" % (build_release,)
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
    shutil.copy2(apk, out)

    size = out.stat().st_size
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    print(f"版本：v{version_name}（{label}，versionCode {version_code}）")
    print(f"输出：{out}")
    print(f"大小：{size} 字节（{size / 1024 / 1024:.2f} MB）")
    print(f"SHA-256：{digest}")


if __name__ == "__main__":
    main()
