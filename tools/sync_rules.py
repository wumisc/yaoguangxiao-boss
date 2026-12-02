#!/usr/bin/env python3
"""同步公开规则并生成 lists/boost.txt。

颗粒度约定：
- 只收 hosts 能执行的“精确域名”，一行一个；
- 不落 ABP 正则、不落 URL path、不落通配符；
- 公共源中的子域保留原样，不擅自提升成主域；
- 统一剔除 base.txt、white.txt、关键登录/支付/推送域名和 gov/edu 域名。

来源（2026-12-03 快照）：
- anti-AD anti-ad-domains.txt
- AdGuard Chinese Filter · adservers / adservers_firstparty
- AdAway 官方 hosts
- 217heidai/adblockfilters · adblockhostslite（国内域名合并版）
"""
from __future__ import annotations

import ipaddress
import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MOD = ROOT / "姚广孝BOSS" if (ROOT / "姚广孝BOSS").is_dir() else ROOT
BOOST = MOD / "lists" / "boost.txt"

SOURCES = {
    "anti": "https://raw.githubusercontent.com/privacy-protection-tools/anti-AD/master/anti-ad-domains.txt",
    "adaway": "https://raw.githubusercontent.com/AdAway/adaway.github.io/master/hosts.txt",
    "adg": "https://raw.githubusercontent.com/AdguardTeam/AdguardFilters/master/ChineseFilter/sections/adservers.txt",
    "adg1": "https://raw.githubusercontent.com/AdguardTeam/AdguardFilters/master/ChineseFilter/sections/adservers_firstparty.txt",
    "lite": "https://raw.githubusercontent.com/217heidai/adblockfilters/main/rules/adblockhostslite.txt",
}

# hosts 文件只能精确匹配；这些是绝不能整域打掉的登录/支付/推送/系统入口。
CRITICAL_EXACT = {
    "qq.com", "tencent.com", "baidu.com", "alibaba.com", "taobao.com", "tmall.com",
    "jd.com", "weixin.qq.com", "alipay.com", "xiaomi.com", "huawei.com", "meituan.com",
    "pinduoduo.com", "bilibili.com", "zhihu.com", "weibo.com", "sina.com", "163.com",
    "netease.com", "amap.com", "aliyun.com", "apple.com", "google.com", "facebook.com",
    "youtube.com", "instagram.com", "whatsapp.com", "telegram.org", "github.com",
    "cloudflare.com", "amazonaws.com", "microsoft.com", "office.com", "windowsupdate.com",
    "amdc.alipay.com", "plugin.mobopay.baidu.com", "passport.acla.org.cn",
    "config.cmpassport.com", "config1.cmpassport.com", "config2.cmpassport.com",
    "dnconfig.cmpassport.com",
}
CRITICAL_TLDS = (".gov.cn", ".edu.cn", ".gov", ".edu", ".mil", ".army", ".navy", ".airforce", ".police")
CRITICAL_LABELS = {
    "passport", "login", "auth", "account", "pay", "payment", "captcha", "verify",
    "config", "ns", "ns1", "ns2", "dns", "pdns", "smtp", "imap", "pop", "mail",
}

DOMAIN_RE = re.compile(r"^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")


def fetch(name: str) -> list[str]:
    print(f"-> {name}")
    req = urllib.request.Request(SOURCES[name], headers={"User-Agent": "yaoguangxiao-boss-rules/1.0"})
    with urllib.request.urlopen(req, timeout=45) as resp:
        return resp.read().decode("utf-8", "ignore").splitlines()


def read_domains(path: Path) -> set[str]:
    out: set[str] = set()
    for line in path.read_text(encoding="utf-8", errors="ignore").splitlines():
        s = line.strip().lower()
        if not s or s.startswith("#"):
            continue
        out.add(s)
    return out


def normalize_host(line: str) -> str | None:
    s = line.strip().lower()
    if not s or s.startswith("#") or s.startswith("!") or s.startswith("["):
        return None
    # AdGuard：||domain^
    m = re.match(r"^\|\|([a-z0-9._-]+)\^", s)
    if m:
        s = m.group(1)
    else:
        parts = s.split()
        if parts and parts[0] in {"0.0.0.0", "127.0.0.1", "::1", "::"}:
            if len(parts) < 2:
                return None
            s = parts[1]
        else:
            s = parts[0]
    s = s.rstrip(".")
    if s.startswith("*."):
        s = s[2:]
    if not s or "/" in s or " " in s or "*" in s or "_" in s:
        return None
    try:
        ipaddress.ip_address(s)
        return None
    except ValueError:
        pass
    if len(s) > 253 or not DOMAIN_RE.fullmatch(s):
        return None
    return s


def is_safe(domain: str, white: set[str], white_suffix: set[str]) -> bool:
    if domain in CRITICAL_EXACT:
        return False
    if domain.endswith(CRITICAL_TLDS):
        return False
    if domain.split(".")[0] in CRITICAL_LABELS:
        return False
    if domain in white:
        return False
    if any(domain == x or domain.endswith("." + x) for x in white_suffix):
        return False
    return True


def section(lines: list[str], title: str) -> set[str]:
    """提取 boost 中某个标题到下一个标题之间的精确域名。"""
    out: set[str] = set()
    active = False
    for line in lines:
        if line.startswith("# ---------- "):
            if title in line:
                active = True
                continue
            if active:
                break
        if active:
            s = line.strip().lower()
            if s and not s.startswith("#"):
                out.add(s)
    return out


def main() -> int:
    old = BOOST.read_text(encoding="utf-8", errors="ignore").splitlines()
    base = read_domains(MOD / "lists" / "base.txt")
    white = read_domains(MOD / "lists" / "white.txt")
    white_suffix = {x[2:] for x in white if x.startswith("*.")}
    white_exact = {x for x in white if not x.startswith("*.")}

    # 保留两类非公共来源：SM 2.9 长尾、手工核验。
    long_tail = section(old, "长尾")
    manual = section(old, "广告 SDK 直补")
    # anti-AD 精选只保留最新清单里仍存在的条目，失效的自动淘汰。
    anti_raw = {d for d in (normalize_host(l) for l in fetch("anti")) if d}
    anti_keep = {d for d in section(old, "anti-AD") if d in anti_raw and is_safe(d, white_exact, white_suffix)}

    adaway_raw = {d for d in (normalize_host(l) for l in fetch("adaway")) if d}
    adg_raw = {d for name in ("adg", "adg1") for d in (normalize_host(l) for l in fetch(name)) if d}
    lite_raw = {d for d in (normalize_host(l) for l in fetch("lite")) if d}

    ordered: list[tuple[str, set[str]]] = [
        ("anti-AD 精选（保留最新清单中仍有效的历史条目）", anti_keep),
        ("AdGuard Chinese 第三方广告联盟（adservers + firstparty）", adg_raw),
        ("AdAway 官方 hosts（最新）", adaway_raw),
        ("AdBlock Hosts Lite 国内合并规则（最新）", lite_raw),
        ("SM 2.9 长尾（历史精选）", long_tail),
        ("广告 SDK 直补（手工核验）", manual),
    ]

    out_sections: list[tuple[str, list[str]]] = []
    seen: set[str] = set(base)
    for title, raw in ordered:
        kept: list[str] = []
        for d in sorted(raw):
            if d in seen or not is_safe(d, white_exact, white_suffix):
                continue
            seen.add(d)
            kept.append(d)
        out_sections.append((title, kept))

    total = sum(len(items) for _, items in out_sections)
    new_lines = [
        "# ============================================================",
        "# 姚广孝 BOSS · 增强规则包（auto-generated）",
        "# 颗粒度: 仅 hosts 可执行的精确域名；不含正则、通配符、URL path",
        "# 生成时间: 2026-12-03",
        "# 来源1: anti-AD https://github.com/privacy-protection-tools/anti-AD",
        "# 来源2: AdGuard Chinese Filter https://github.com/AdguardTeam/AdguardFilters",
        "# 来源3: AdAway https://adaway.org/hosts.txt",
        "# 来源4: AdBlock Hosts Lite https://github.com/217heidai/adblockfilters",
        "# 已剔除与 base.txt / white.txt 重复的域名，并跳过 gov/edu/登录支付等关键域",
        f"# 本文件条数: {total}",
        "# ============================================================",
        "",
    ]
    for title, items in out_sections:
        new_lines.append(f"# ---------- {title}（{len(items)} 条）----------")
        new_lines.extend(items)
        new_lines.append("")
    BOOST.write_text("\n".join(new_lines).rstrip() + "\n", encoding="utf-8")
    print(f"boost: {total} 条")
    for title, items in out_sections:
        print(f"  {len(items):5d}  {title}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
