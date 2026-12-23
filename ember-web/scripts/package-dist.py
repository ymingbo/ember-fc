#!/usr/bin/env python3
# ------------------------------------------------------------------------
# 名称：package-dist.py
# 说明：把 web/dist 打成分发用的 zip 包。
# 用法：python3 scripts/package-dist.py [输出目录]
#
#   默认输出到项目根的 dist-packages/ 目录，文件名带版本号。
#   版本号从 web/src/App.tsx 读，不手写，避免包名和界面显示的版本对不上。
#
#   **两套号分工（2026-12-11 先生定，方案 B）**：
#     开发/测试包（默认）   EmberFC-web-v{RELEASE_VERSION}-test-w{WORK_VERSION}[-{suffix}].zip
#                           例：EmberFC-web-v1.5.1-test-w3.17.40-full.zip
#                           带上工作区号，才分得清是第几个测试版。
#     正式发布包（--release）EmberFC-web-v{RELEASE_VERSION}[-{suffix}].zip
#                           例：EmberFC-web-v1.5.1.zip
#                           只在真正推仓库 / 发 Release 时用。
#
#   🔴 命名规范（2026-12-22 先生明确统一，工作区发送用）：
#     正式包  EmberFC-web-v{版本号}.zip
#     测试包  EmberFC-web-v{版本号}-test-w{开发版本号}[-{suffix}].zip
#     suffix 只有 full（带 ROM）/ dist（覆盖更新）两种，默认 full。
#     **这套命名只用于工作区打包发给先生**；发布到仓库的格式不变，
#     仍走 publish_submit.py 的既有发布标准。
#
#   两种打包模式：
#     默认        不含 ROM 二进制，供覆盖更新（用户已有 roms/）
#     --full      含 ROM 二进制，供首次部署
#
#   打包前必须已经跑过 scripts/build-all.sh 或 web 下的 npm run build，
#   否则 web/dist 不存在会直接报错退出。
# ------------------------------------------------------------------------

import os
import re
import sys
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent          # ember-web/
DIST = ROOT / "web" / "dist"
APP_TSX = ROOT / "web" / "src" / "App.tsx"

# ROM / 磁盘镜像：--full 模式才带上
ROM_SUFFIXES = {".rom", ".nes", ".bin", ".fds", ".unf", ".unif"}


def read_version(name: str) -> str:
    """从 App.tsx 里读指定版本号常量，读不到就报错，不猜版本号。"""
    text = APP_TSX.read_text(encoding="utf-8")
    m = re.search(rf"{name}(?:\s*:\s*string)?\s*=\s*'([^']+)'", text)
    if not m:
        sys.exit(f"错误：在 {APP_TSX} 里找不到 {name}，无法确定版本号。")
    return m.group(1)


def read_release_version() -> str:
    """对外发布号（RELEASE_VERSION）—— 界面显示的那个，只在推仓库时 +1。"""
    return read_version("RELEASE_VERSION")


def read_work_version() -> str:
    """工作区迭代号（WORK_VERSION）—— 每次打测试包 +1，用来区分第几版。"""
    return read_version("WORK_VERSION")


def collect_files(include_roms: bool):
    """返回 (相对路径列表, 被跳过的 ROM 文件数)。"""
    kept, rom_skipped = [], 0
    for path in sorted(DIST.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(DIST)
        # sourcemap 不随包分发
        if path.suffix == ".map":
            continue
        # 临时测试副本（__ 前缀）不打包
        if path.name.startswith("__"):
            continue
        if not include_roms and (path.suffix.lower() in ROM_SUFFIXES or rel.parts[0] == "floppies"):
            rom_skipped += 1
            continue
        kept.append(rel)
    return kept, rom_skipped


def main() -> None:
    if not DIST.is_dir():
        sys.exit(f"错误：找不到 {DIST}。请先构建前端（npm run build 或 scripts/build-all.sh）。")

    if not (DIST / "使用说明.txt").is_file():
        sys.exit(
            f"错误：{DIST / '使用说明.txt'} 不存在。\n"
            "该文件由 web/public/使用说明.txt 在构建时复制过来，"
            "请确认它还在，然后重新构建前端。"
        )

    include_roms = "--full" in sys.argv
    is_release = "--release" in sys.argv
    out_dir = ROOT.parent / "dist-packages"
    for arg in sys.argv[1:]:
        if not arg.startswith("--"):
            out_dir = Path(arg)
    out_dir.mkdir(parents=True, exist_ok=True)

    version = read_release_version()
    # 开发/测试包带上工作区号，否则各版测试包全叫同一个名字，分不清是第几个（先生 2026-12-11 定）
    #
    # 🔴 命名规范（2026-12-22 先生明确统一）：
    #   正式包  EmberFC-web-v{版本号}.zip
    #   测试包  EmberFC-web-v{版本号}-test-w{开发版本号}-{suffix}.zip
    #   suffix = full（带 ROM）/ dist（覆盖更新），只在测试包名里体现；
    #   正式发布走 publish_submit.py，不经过本脚本的命名。
    if is_release:
        name_version = f"v{version}"
        suffix = ""
        label = "正式发布版"
    else:
        name_version = f"v{version}-test-w{read_work_version()}"
        suffix = "full" if include_roms else "dist"
        label = "开发测试版"
    suffix_part = f"-{suffix}" if suffix else ""
    out = out_dir / f"EmberFC-web-{name_version}{suffix_part}.zip"
    if out.exists():
        out.unlink()

    files, rom_skipped = collect_files(include_roms)

    # 包内统一套一层 ember-web/ 目录：解压后是一个干净的文件夹，
    # 不会把一堆文件散落到用户当前目录里。
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
        for rel in files:
            zf.write(DIST / rel, Path("ember-fc") / rel)

    size = out.stat().st_size
    print(f"版本：{name_version}（{label}，{'完整部署版，含 ROM' if include_roms else '覆盖更新版，不含 ROM'}）")
    print(f"打包：{len(files)} 个文件")
    if rom_skipped:
        print(f"       跳过 {rom_skipped} 个 ROM 二进制（覆盖更新用 --full 才包含）")
    print(f"输出：{out}")
    print(f"大小：{size / 1024 / 1024:.2f} MB")

    import hashlib

    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    print(f"SHA-256：{digest}")


if __name__ == "__main__":
    main()
