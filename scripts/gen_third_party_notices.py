#!/usr/bin/env python3
"""汇总 ember/core/third_party/*/third-party.json，生成 THIRD_PARTY_NOTICES.md。

背景（第三方全栈审核 P2-10 技术侧）：
    Web 与安卓两端的「关于」对话框都写着
    「完整许可与第三方版权声明见项目仓库」，但项目根从来没有这份文件。
    本脚本按仓库里**已有的** 10 份 third-party.json 与各自许可全文，
    汇总成一份客观清单 —— 不修改任何许可口径文案，不做法律判断。

用法：
    python3 scripts/gen_third_party_notices.py            # 写 THIRD_PARTY_NOTICES.md
    python3 scripts/gen_third_party_notices.py --check    # 只校验是否与仓库一致（CI 用）
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
THIRD_PARTY_DIR = ROOT / "ember" / "core" / "third_party"
OUTPUT = ROOT / "THIRD_PARTY_NOTICES.md"


def load_entries() -> list[dict]:
    """读取每个依赖目录的 third-party.json，并按目录名排序（输出稳定）。"""
    entries: list[dict] = []
    for folder in sorted(p for p in THIRD_PARTY_DIR.iterdir() if p.is_dir()):
        declaration = folder / "third-party.json"
        if not declaration.is_file():
            raise SystemExit(f"缺少声明文件：{declaration}")
        data = json.loads(declaration.read_text(encoding="utf-8"))
        for key in ("name", "license", "licenseFile", "homepage", "usage"):
            if not data.get(key):
                raise SystemExit(f"{declaration} 缺少字段 {key}")
        license_path = folder / data["licenseFile"]
        if not license_path.is_file():
            raise SystemExit(f"{declaration} 指向的许可全文不存在：{license_path}")
        entries.append(
            {
                "dir": folder.name,
                "name": data["name"],
                "version": data.get("version", ""),
                "authors": data.get("authors", []),
                "license": data["license"],
                "licenseFile": data["licenseFile"],
                "licenseText": license_path.read_text(encoding="utf-8", errors="replace"),
                "homepage": data["homepage"],
                "usage": data["usage"],
                "derivation": data.get("derivation", ""),
                "licenseCompat": data.get("license-compat", ""),
            }
        )
    return entries


def render(entries: list[dict]) -> str:
    lines: list[str] = []
    lines.append("# 第三方许可声明")
    lines.append("")
    lines.append(
        "本文件由 `scripts/gen_third_party_notices.py` 依据仓库内 "
        "`ember/core/third_party/*/third-party.json` 生成，内容与那些声明一一对应。"
    )
    lines.append("")
    lines.append(f"共 {len(entries)} 个第三方组件：")
    lines.append("")
    lines.append("| 组件 | 版本 | 许可 | 项目地址 |")
    lines.append("|---|---|---|---|")
    for e in entries:
        version = e["version"] or "—"
        lines.append(
            f"| {e['name']} | {version} | {e['license']} | {e['homepage']} |"
        )
    lines.append("")
    lines.append("## 逐项说明与许可全文")
    lines.append("")
    for e in entries:
        lines.append(f"### {e['name']}")
        lines.append("")
        if e["version"]:
            lines.append(f"- 版本：{e['version']}")
        if e["authors"]:
            lines.append(f"- 作者：{'; '.join(e['authors'])}")
        lines.append(f"- 许可：{e['license']}")
        lines.append(f"- 项目地址：{e['homepage']}")
        lines.append(f"- 用途：{e['usage']}")
        if e.get("derivation"):
            lines.append(f"- 来源与依据（derivation）：{e['derivation']}")
        if e.get("licenseCompat"):
            lines.append(f"- 许可兼容性（license-compat）：{e['licenseCompat']}")
        lines.append(f"- 许可全文：`ember/core/third_party/{e['dir']}/{e['licenseFile']}`")
        lines.append("")
        lines.append("```")
        lines.append(e["licenseText"].rstrip())
        lines.append("```")
        lines.append("")
    return "\n".join(lines).rstrip() + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check",
        action="store_true",
        help="只校验仓库里的 THIRD_PARTY_NOTICES.md 是否与声明一致（不写文件）",
    )
    args = parser.parse_args()

    text = render(load_entries())
    if args.check:
        if not OUTPUT.is_file():
            print(f"缺少 {OUTPUT.name}，请运行本脚本生成", file=sys.stderr)
            return 1
        if OUTPUT.read_text(encoding="utf-8") != text:
            print(f"{OUTPUT.name} 与 third-party.json 不一致，请重新生成", file=sys.stderr)
            return 1
        print(f"{OUTPUT.name} 与 third-party.json 一致")
        return 0

    OUTPUT.write_text(text, encoding="utf-8")
    print(f"已生成 {OUTPUT.relative_to(ROOT)}（{OUTPUT.stat().st_size} 字节）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
